// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import me.jxl.kiosk.plugins.PluginHost;

public final class PluginTest {
    static int assertions;
    static boolean testBuild;
    static void check(boolean ok,String message) { assertions++; if(!ok) throw new AssertionError(message); }
    static Map<String,Object> settings(Object... pairs) {
        Map<String,Object> m=new HashMap<>(); for(int i=0;i<pairs.length;i+=2) m.put((String)pairs[i],pairs[i+1]); return m;
    }
    static byte[] image(int marker,int size) {
        byte[] b=new byte[Math.max(size,10)]; b[0]=(byte)255; b[1]=(byte)216; b[2]=(byte)marker; b[b.length-2]=(byte)255; b[b.length-1]=(byte)217; return b;
    }
    static byte[] archive(int count) {
        StringBuilder s=new StringBuilder("{\"images\":[");
        for(int i=0;i<count;i++) {
            if(i>0) s.append(',');
            s.append("{\"urlbase\":\"/th?id=OHR.Photo").append(i).append("_EN123\",\"startdate\":\"20261019\",\"copyright\":\"Photo ").append(i).append(" & <credit>\"}");
        }
        return s.append("]}").toString().getBytes(StandardCharsets.UTF_8);
    }
    static void await(BooleanSupplier test,String message) throws Exception {
        long until=System.currentTimeMillis()+8000;
        while(!test.getAsBoolean() && System.currentTimeMillis()<until) Thread.sleep(20);
        check(test.getAsBoolean(),message);
    }
    static final class FakeHttp implements Http {
        final AtomicInteger archives=new AtomicInteger(),images=new AtomicInteger();
        volatile boolean offline,blocked,aborted,failImages;
        volatile byte[] feed=archive(3);
        @Override public byte[] get(String url,int max) throws IOException {
            if(url.contains("HPImageArchive")) {
                archives.incrementAndGet();
                while(blocked && !aborted) try { Thread.sleep(10); } catch(InterruptedException e) { throw new InterruptedIOException(); }
                if(offline || aborted) throw new IOException("Offline");
                return feed;
            }
            images.incrementAndGet(); if(offline || aborted || failImages) throw new IOException("Offline");
            return image(url.contains("Photo0")?1:url.contains("Photo1")?2:3,100);
        }
        @Override public void abort() { aborted=true; blocked=false; }
    }
    static class Host implements PluginHost {
        final Path storage; volatile Slides slides;
        volatile boolean touch;
        volatile int registrations;
        volatile String webKey="",webTitle="",html="";
        public void publishScreensaver(String key,String title,String html) {
            check(html.getBytes(StandardCharsets.UTF_8).length<=WebSlides.LIMIT,"WebView size limit");
            webKey=key; webTitle=title; this.html=html;
        }
        final Set<String> subscriptions=ConcurrentHashMap.newKeySet();
        volatile String status="",modeTitle="",modeKey=""; volatile boolean error;
        Host(Path storage) { this.storage=storage; }
        public void showWindow(String a,String b,String c) { throw new AssertionError("No overlay"); }
        public void hideWindow() {} public void log(String message) {}
        public String dataDirectory() { return storage.toString(); }
        public void subscribe(String name) { subscriptions.add(name); }
        public void executeCommand(String name,Map<String,Object> args,CommandCallback callback) { callback.onResult(true,true,null); }
        public void publishScreensaverView(String key,String title,me.jxl.kiosk.plugins.OverlayFactory factory,boolean touch) {
            modeKey=key; modeTitle=title; this.touch=touch; slides=(Slides)factory; registrations++;
        }
        public void status(String text,boolean error) { status=text; this.error=error; }
        Slides.Slide current() { return slides==null?null:slides.current(); }
        String last() {
            Slides.Slide slide=current();
            return slide==null?"":slide.key==null?slide.text:slide.key;
        }
        boolean hasPhoto() { Slides.Slide slide=current(); return slide!=null && slide.jpeg!=null; }
    }
    static void unitTests(Path temp) throws Exception {
        Config defaults=new Config(settings());
        check(defaults.count==7 && defaults.interval==60 && defaults.hours==24 && !defaults.contain && !defaults.blurredBackground,"defaults");
        check(!new Config(settings("fit","Fill screen")).contain && !new Config(settings("fit","unknown")).contain,"fill and unknown values retain cover behavior");
        check(new Config(settings("fit","Blurred background")).contain && new Config(settings("fit","Blurred background")).blurredBackground,"blurred setting selects whole photo");
        Config clamped=new Config(settings("count",100,"interval",Double.NaN,"refreshHours",0,"market","evil.com","fit","Whole image"));
        check(clamped.count==8 && clamped.interval==60 && clamped.hours==1 && clamped.market.equals("en-US") && clamped.contain,"settings validation");
        List<Bing.Photo> photos=Bing.parse(archive(10),defaults);
        check(photos.size()==7,"archive bounded to requested count");
        check(Bing.archiveUrl(defaults).contains("n=7&mkt=en-US"),"direct archive URL");
        String duplicates=new String(archive(1),StandardCharsets.UTF_8).replace("]}",","+new String(archive(1),StandardCharsets.UTF_8).substring(11));
        check(Bing.parse(duplicates.getBytes(StandardCharsets.UTF_8),defaults).size()==1,"duplicate images skipped");
        check(Bing.parse("{\"images\":[]}".getBytes(StandardCharsets.UTF_8),defaults).isEmpty(),"explicit empty feed is authoritative");
        for(String invalid:new String[]{"{}","{","{\"images\":[{\"urlbase\":\"https://evil.com/x\",\"startdate\":\"20261019\"}]}"}) {
            boolean rejected=false; try { Bing.parse(invalid.getBytes(StandardCharsets.UTF_8),defaults); } catch(IOException e) { rejected=true; }
            check(rejected,"invalid archive rejected");
        }
        boolean deepRejected=false;
        try { Json.parse(String.join("",Collections.nCopies(100,"["))+"0"+String.join("",Collections.nCopies(100,"]"))); }
        catch(IllegalArgumentException e) { deepRejected=true; }
        check(deepRejected,"excessive JSON nesting rejected without overflowing stack");
        for(String bad:new String[]{"http://www.bing.com/x","https://evil.com/x","https://www.bing.com:444/x","https://user@www.bing.com/x","https://www.bing.com.evil.com/x"}) {
            boolean rejected=false; try { Http.Network.safeUrl(bad); } catch(IOException e) { rejected=true; }
            check(rejected,"untrusted network URL rejected");
        }
        AtomicInteger attempts=new AtomicInteger();
        byte[] small=Bing.download((url,max)->image(1,attempts.incrementAndGet()==1?Bing.MAX_IMAGE+1:100),photos.get(0),defaults);
        check(attempts.get()==2 && small.length==100,"oversize image retries smaller resolution");
        boolean rejected=false; try { Bing.download((url,max)->"not a jpeg".getBytes(StandardCharsets.UTF_8),photos.get(0),defaults); } catch(IOException e) { rejected=true; }
        check(rejected,"HTML response not accepted as an image");
        check(defaults.fade && !defaults.tapNext && !defaults.swipe && !defaults.touch(),"default fade and touch policy");
        byte[] large=image(1,Bing.MAX_IMAGE);
        Slides.Slide slide=new Slides.Slide(photos.get(0),large,new Config(settings("caption",true,"fit","Whole image")));
        check(slide.jpeg==large && slide.config.contain && slide.text.contains("<credit>"),"original JPEG and literal caption");
        check(new Slides.Slide(photos.get(0),small,defaults).text.isEmpty(),"caption disabled");
        check(Bing.download((url,max)->large,photos.get(0),defaults)==large,"native image exceeds old HTML limit");
        for(byte[] bad:new byte[][]{null,new byte[0],image(2,Bing.MAX_IMAGE+1)}) {
            boolean invalid=false;
            try { new Slides.Slide(photos.get(0),bad,defaults); } catch(IllegalArgumentException ex) { invalid=true; }
            check(invalid,"invalid or oversized JPEG rejected");
        }
        for(int n=0;n<64;n++) {
            byte[] data=new byte[n]; new Random(n).nextBytes(data);
            check(WebSlides.base64(data).equals(Base64.getEncoder().encodeToString(data)),"Android 7 Base64");
        }
        byte[] reduced=image(9,WebSlides.MAX_JPEG);
        Config blur=new Config(settings("caption",true,"fit","Blurred background"));
        Slides.Slide big=new Slides.Slide(photos.get(0),large,blur);
        String html=WebSlides.render(big,bytes->{ check(bytes==large,"shrink original"); return reduced; });
        check(big.jpeg==large && html.contains(WebSlides.base64(reduced)),"native retains original bytes");
        check(html.contains("class='blur'") && html.contains("&amp; &lt;credit&gt;"),"blurred, escaped WebView");
        check(html.indexOf("data:image/jpeg")==html.lastIndexOf("data:image/jpeg") &&
                html.getBytes(StandardCharsets.UTF_8).length<=WebSlides.LIMIT,"single embedded JPEG within limit");
        check(!html.contains("https:") && !html.contains("<script"),"self contained");
        check(WebSlides.render(new Slides.Slide(photos.get(0),small,defaults),
                bytes->{throw new AssertionError("small JPEG resized");}).contains("object-fit:cover"),"direct small JPEG");
        Cache cache=new Cache(temp.resolve("cache").toFile());
        cache.commit(defaults,photos.subList(0,1),0);
        cache.put(photos.get(0),small); cache.commit(defaults,photos.subList(0,1),123);
        Cache reopened=new Cache(temp.resolve("cache").toFile());
        check(reopened.load(defaults).photos.size()==1 && reopened.load(defaults).updated==123,"offline cache survives recreation");
        cache.commit(defaults,photos.subList(1,2),0);
        cache.put(photos.get(1),image(2,100)); cache.commit(defaults,photos.subList(1,2),456);
        check(cache.get(photos.get(0))==null && cache.get(photos.get(1))!=null,"old cache images pruned after commit");
        Path index=temp.resolve("cache/index.bin"); Files.move(index,temp.resolve("cache/index.bin.bak"));
        check(cache.load(defaults).updated==456,"interrupted cache replacement recovers backup");
        Files.write(temp.resolve("cache/"+photos.get(1).key+".jpg"),new byte[]{1,2});
        check(cache.load(defaults).photos.isEmpty(),"damaged cached JPEG skipped");
    }
    static void configurationRace(Path temp) throws Exception {
        FakeHttp network=new FakeHttp(); network.blocked=true;
        Host host=new Host(temp.resolve("race")); BingPlugin plugin=new BingPlugin(network);
        plugin.start(host,settings("count",3));
        try {
            await(()->network.archives.get()==1,"initial refresh has started");
            plugin.configure(settings("count",1,"market","nl-NL"));
            Thread.sleep(100); network.blocked=false;
            await(()->host.status.contains("1 photo available"),"latest settings replace an in-flight request");
            check(network.images.get()==1,"obsolete request did not download unused images");
            check(new Cache(host.storage.toFile()).load(new Config(settings())).photos.size()==1,"only latest requested set committed");
        } finally { plugin.stop(); }
        Host fallback=new Host(temp.resolve("memory")) {
            @Override public String dataDirectory() { throw new IllegalStateException("Cannot create plugin storage"); }
        };
        BingPlugin memory=new BingPlugin(new FakeHttp()); memory.start(fallback,settings("count",3));
        try { await(()->fallback.status.contains("Internet is needed again after a restart"),"missing writable cache has visible memory fallback"); }
        finally { memory.stop(); }
    }
    static void lifecycle(Path temp) throws Exception {
        Map<String,Object> s=settings("interval",5,"count",3);
        FakeHttp network=new FakeHttp(); Host host=new Host(temp.resolve("plugin")); BingPlugin plugin=new BingPlugin(network);
        long before=System.nanoTime(); plugin.start(host,s); check((System.nanoTime()-before)/1000000<500,"start is non-blocking");
        try {
            await(()->host.status.contains("3 photos available"),"all three images downloaded");
            await(()->host.hasPhoto(),"first photo has actually been published");
            String suffix=testBuild?" (Test)":"";
            await(()->host.html.contains("data:image/jpeg"),"WebView has a photo");
            check(("Slideshow"+suffix).equals(host.webTitle) && "bing".equals(host.webKey),"original WebView key retained");
            check(("Slideshow Native"+suffix).equals(host.modeTitle) && "bing_native".equals(host.modeKey),"distinct native mode");
            check(BingPlugin.NATIVE_MODE.equals(BingPlugin.MODE+"_native"),"native runtime ID");
            check(BingPlugin.MODE.equals(testBuild?"plugin:kiosk-satellite-bing-wallpapers-test:bing":"plugin:kiosk-satellite-bing-wallpapers:bing"),"runtime mode matches the installed build identity");
            check(network.images.get()==3,"initial prefetch stores every photo");
            check(host.subscriptions.equals(new HashSet<>(Arrays.asList("screensaver.state","screensaver.view","screen.state","screensaver.slide"))),"host subscriptions");
            String first=host.last(); await(()->!host.last().equals(first),"timer advances without another download");
            check(network.images.get()==3,"slideshow uses local images");
            plugin.onEvent("ks.screen.state",settings("on",false)); Thread.sleep(200);
            String off=host.last(); Thread.sleep(5500); check(host.last().equals(off),"screen off pauses slideshow");
            network.offline=true; plugin.execute("refresh",settings());
            await(()->host.error && host.status.contains("Unable to update photos"),"offline refresh reports useful error");
            plugin.execute("next",settings()); await(()->!host.last().equals(off),"offline next photo uses cache");
            plugin.configure(settings("count",3,"interval",5,"fit","Whole image","caption",true));
            await(()->host.current().config.contain && host.current().text.contains("<credit>"),"settings redraw current photo");
            int downloads=network.images.get();
            plugin.configure(settings("count",3,"interval",5,"fit","Blurred background","caption",true));
            await(()->host.current().config.blurredBackground && host.current().text.contains("<credit>"),"blurred setting redraws current photo");
            check(network.images.get()==downloads,"switching fit uses the cached photo");
            plugin.onEvent("ks.screen.state",settings("on",true));
            plugin.onEvent("ks.screensaver.view",settings("view",testBuild?"plugin:kiosk-satellite-bing-wallpapers:bing":"plugin:kiosk-satellite-bing-wallpapers-test:bing")); Thread.sleep(200);
            String clock=host.last(); Thread.sleep(5500); check(host.last().equals(clock),"other build screensaver mode pauses slideshow");
            plugin.onEvent("ks.screensaver.view",settings("view",BingPlugin.MODE));
            await(()->!host.last().equals(clock),"returning to Bing resumes after interval");
            await(()->host.html.contains(WebSlides.base64(host.current().jpeg)),"WebView follows timer");
            plugin.onEvent("ks.screensaver.view",settings("view",BingPlugin.NATIVE_MODE));
            String nativeFirst=host.last(), inactivePage=host.html;
            await(()->!host.last().equals(nativeFirst),"native timer advances");
            check(host.html.equals(inactivePage),"no hidden WebView rebuild on native transition");
            plugin.onEvent("ks.screensaver.view",settings("view",BingPlugin.MODE));
            await(()->host.html.contains(WebSlides.base64(host.current().jpeg)),"switch restores same frame");
            check(network.images.get()==downloads,"both modes share offline cache");
            network.offline=false; network.blocked=true; plugin.execute("refresh",settings());
            await(()->network.archives.get()>=3,"network request running");
            long stop=System.nanoTime(); plugin.stop(); check((System.nanoTime()-stop)/1000000<2500,"stop interrupts download within callback deadline");
            int count=host.registrations; Thread.sleep(300); check(host.registrations==count,"no publication after stop");
        } finally { plugin.stop(); }
        FakeHttp offline=new FakeHttp(); offline.offline=true; Host restarted=new Host(host.storage); BingPlugin again=new BingPlugin(offline);
        again.start(restarted,s);
        try {
            await(()->restarted.hasPhoto(),"offline restart displays persisted photo");
            await(()->restarted.html.contains("data:image/jpeg"),"offline WebView available after restart");
            String old=restarted.last(); again.execute("next",settings()); await(()->!restarted.last().equals(old),"offline restart retains multiple images");
        } finally { again.stop(); }

        // Clear in KS stops the plugin, deletes its stored files and starts a fresh instance.
        try(DirectoryStream<Path> files=Files.newDirectoryStream(host.storage)) {
            for(Path file:files) Files.delete(file);
        }
        FakeHttp afterClear=new FakeHttp(); afterClear.offline=true;
        Host cleared=new Host(host.storage); BingPlugin replacement=new BingPlugin(afterClear);
        replacement.start(cleared,s);
        try {
            await(()->cleared.status.contains("Unable to update photos"),"cleared storage starts empty offline");
            check(!cleared.hasPhoto(),"cleared photos are never published");
            check(!Files.exists(host.storage.resolve("index.bin")),"cleared index stays absent offline");
            afterClear.offline=false;
            replacement.execute("refresh",settings());
            await(()->cleared.status.contains("3 photos available"),"online refresh repopulates cleared storage");
            check(CacheTest.jpgCount(host.storage)==3 && Files.isRegularFile(host.storage.resolve("index.bin")),"plugin storage holds the new photos and index");
        } finally { replacement.stop(); }
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=1 || !(args[0].equals("test") || args[0].equals("production"))) throw new IllegalArgumentException("Expected build identity");
        testBuild=args[0].equals("test");
        Path temp=Files.createTempDirectory("bing-test-cache-");
        try { unitTests(temp); NavigationTest.run(temp); lifecycle(temp); configurationRace(temp); CacheTest.run(temp); PublicationTest.run(temp); TextsTest.run(temp); System.out.println("PASS: "+assertions+" assertions (navigation, swipes, archive, bounds, rendering, disk cache, timing, offline, lifecycle, settings races, feed reconciliation, publication pacing, English texts)"); }
        finally { try(java.util.stream.Stream<Path> paths=Files.walk(temp)) { paths.sorted(Comparator.reverseOrder()).forEach(p->{try {Files.delete(p);}catch(IOException e){throw new UncheckedIOException(e);}}); } }
    }
}
