// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.PluginHost;

/** SDK callbacks enqueue work; network I/O never holds up the slideshow or KS. */
public final class BingPlugin implements KioskPlugin {
    static final String MODE="plugin:"+BuildIdentity.PLUGIN_ID+":bing";
    static final String NATIVE_MODE=MODE+"_native";
    private final Http http;
    private final WebSlides.Shrinker shrinker;
    private ExecutorService webWorker;
    private volatile boolean stopped=true;
    private volatile Config config;
    private PluginHost host;
    private final Texts texts=new Texts();
    private boolean storageProblem;
    private ScheduledExecutorService state;
    private ExecutorService io;
    // All remaining state belongs exclusively to the state executor, except cache (I/O executor).
    private Cache cache;
    private boolean persistent, initialized, loading, active, screenOn=true, viewKnown;
    private String view;
    private Slides slides;
    private Boolean registeredTouch;
    private ScheduledFuture<?> pendingPublication;
    private long nextPublication;
    private boolean webDirty, buildingWeb;
    private String pendingHtml, lastHtml;
    private ScheduledFuture<?> pendingWeb;
    private long stateEvent, screenEvent, nextRefresh, nextSlide;
    private int failures;
    private List<Frame> frames=new ArrayList<>();
    private final PhotoOrder order=new PhotoOrder();
    private static final class Frame {
        final Bing.Photo photo; final byte[] bytes;
        Frame(Bing.Photo photo,byte[] bytes) { this.photo=photo; this.bytes=bytes; }
    }
    public BingPlugin() { this(new Http.Network()); }
    BingPlugin(Http http) { this(http,PhotoBitmap::shrink); }
    BingPlugin(Http http,WebSlides.Shrinker shrinker) { this.http=http; this.shrinker=shrinker; }

    @Override public void start(PluginHost host,Map<String,Object> settings) {
        this.host=host; this.config=new Config(settings); stopped=false;
        slides=new Slides(direction -> post(() -> step(direction)),texts);
        state=Executors.newSingleThreadScheduledExecutor(r -> daemon(r,"bing-slideshow"));
        webWorker=Executors.newSingleThreadExecutor(r -> daemon(r,"bing-web"));
        io=Executors.newSingleThreadExecutor(r -> daemon(r,"bing-download"));
        post(() -> {
            registerView();
            message(texts.get("loading"));
            try { texts.choices(host); }
            catch(RuntimeException|LinkageError error) { diagnostic("Setting choices unavailable",error); }
            try {
                host.subscribe("screensaver.state"); host.subscribe("screensaver.view"); host.subscribe("screen.state");
                long initialState=stateEvent, initialScreen=screenEvent;
                host.executeCommand("isScreensaverActive",Collections.emptyMap(),(ok,data,error) -> post(() -> {
                    if(ok && stateEvent==initialState) { active=Boolean.TRUE.equals(data); resetTimer(); }
                }));
                host.executeCommand("isScreenOn",Collections.emptyMap(),(ok,data,error) -> post(() -> {
                    if(ok && screenEvent==initialScreen) { screenOn=!Boolean.FALSE.equals(data); resetTimer(); }
                }));
            } catch(RuntimeException error) { diagnostic("State events unavailable",error); status(texts.get("stateError"),true); }
            try { host.subscribe("screensaver.slide"); }
            catch(IllegalArgumentException olderHost) { /* KS before 2026.12.34 */ }
            catch(RuntimeException error) { diagnostic("Slide buttons unavailable",error); }
            Config initial=config;
            io.execute(() -> initialize(initial));
        });
        state.scheduleWithFixedDelay(() -> { if(!stopped) try { tick(); } catch(RuntimeException error) { diagnostic("Slideshow error",error); status(texts.get("slideshowError"),true); } },1,1,TimeUnit.SECONDS);
    }
    private static Thread daemon(Runnable task,String name) { Thread t=new Thread(task,name); t.setDaemon(true); return t; }
    private void post(Runnable task) {
        ScheduledExecutorService executor=state;
        if(stopped || executor==null) return;
        try { executor.execute(() -> { if(!stopped) task.run(); }); } catch(RejectedExecutionException ignored) { }
    }
    private void initialize(Config initial) {
        String warning=""; Cache.Snapshot snapshot=null; List<Frame> loaded=new ArrayList<>();
        try {
            cache=new Cache(new File(host.dataDirectory()));
            persistent=true;
        } catch(IOException|RuntimeException error) {
            try { cache=new Cache(null); } catch(IOException impossible) { throw new IllegalStateException(impossible); }
            diagnostic("Disk cache unavailable",error); warning=texts.get("memory");
        }
        try {
            snapshot=cache.load(initial);
            if(snapshot!=null) loaded=readFrames(snapshot.photos);
            cache.prune(snapshot==null?Collections.emptyList():snapshot.photos);
        } catch(IOException error) {
            diagnostic("Cache recovery needed",error); warning=texts.get("storage");
            try { cache.commit(initial,Collections.emptyList(),0); }
            catch(IOException cleanup) { diagnostic("Cache cleanup failed",cleanup); storageProblem=true; warning=texts.get("storage"); }
        }
        final Cache.Snapshot saved=snapshot; final List<Frame> ready=loaded; final String note=warning;
        post(() -> {
            initialized=true;
            if(!ready.isEmpty()) install(ready);
            long age=saved==null?Long.MAX_VALUE:Math.max(0,System.currentTimeMillis()-saved.updated);
            boolean fresh=saved!=null && saved.source.equals(config.sourceKey()) && ready.size()==saved.photos.size()
                    && age<config.hours*3600000L;
            nextRefresh=fresh?now()+config.hours*3600000L-age:0;
            if(fresh && ready.isEmpty()) message(texts.get("empty"));
            status(texts.ready(ready.size())+(note.isEmpty()?"":" "+note),!note.isEmpty());
            tick();
        });
    }
    @Override public void configure(Map<String,Object> settings) {
        Config next=new Config(settings);
        post(() -> {
            Config previous=config; config=next;
            if(!previous.sourceKey().equals(next.sourceKey()) || previous.hours!=next.hours) nextRefresh=0;
            registerView();
            updateOrder();
            render(); resetTimer(); tick();
        });
    }
    @Override public void execute(String command,Map<String,Object> args) {
        if("next".equals(command)) post(() -> step(1));
        else if("previous".equals(command)) post(() -> step(-1));
        else if("refresh".equals(command)) post(() -> { nextRefresh=0; tick(); });
        else throw new IllegalArgumentException("Unknown command: "+command);
    }
    @Override public void onEvent(String event,Map<String,Object> payload) {
        if(payload==null) return;
        Map<String,Object> copy=new HashMap<>(payload);
        post(() -> {
            if("settings.choices".equals(event)) {
                String run=String.valueOf(copy.get("run"));
                try { texts.choices(host); host.setupResult(run,"success",texts.get("choicesReady")); }
                catch(RuntimeException|LinkageError error) {
                    diagnostic("Setting choices refresh failed",error);
                    try { host.setupResult(run,"error",texts.get("choicesError")); }
                    catch(RuntimeException|LinkageError ignored) { }
                }
                return;
            }
            if("ks.screensaver.slide".equals(event)) {
                // KS delivers these only to the plugin currently on screen.
                Object direction=copy.get("direction");
                if("next".equals(direction)) step(1);
                else if("previous".equals(direction)) step(-1);
                return;
            }
            if("ks.screensaver.state".equals(event)) { stateEvent++; active=Boolean.TRUE.equals(copy.get("active")); }
            else if("ks.screensaver.view".equals(event)) { viewKnown=true; view=copy.get("view") instanceof String?(String)copy.get("view"):null; }
            else if("ks.screen.state".equals(event)) { screenEvent++; screenOn=!Boolean.FALSE.equals(copy.get("on")); }
            else return;
            resetTimer();
            flushWeb();
        });
    }
    private boolean visible() { return active && screenOn && (!viewKnown || MODE.equals(view) || NATIVE_MODE.equals(view)); }
    private static long now() { return System.nanoTime()/1000000; }
    private void resetTimer() { nextSlide=now()+config.interval*1000L; }
    private void tick() {
        if(stopped || !initialized) return;
        long time=now();
        if(visible() && frames.size()>1 && time>=nextSlide) step(1);
        if(!loading && time>=nextRefresh) {
            loading=true;
            Config requested=config;
            io.execute(() -> refresh(requested));
        }
    }
    private List<Frame> readFrames(List<Bing.Photo> photos) throws IOException {
        List<Frame> result=new ArrayList<>();
        for(Bing.Photo p:photos) { byte[] bytes=cache.get(p); if(bytes!=null) result.add(new Frame(p,bytes)); }
        return result;
    }
    private void refresh(Config requested) {
        List<Frame> result=null; int wanted=0; String error=null;
        try {
            List<Bing.Photo> photos=Bing.parse(http.get(Bing.archiveUrl(requested),128*1024),requested);
            if(stopped) return;
            if(!requested.sourceKey().equals(config.sourceKey())) {
                post(() -> { loading=false; nextRefresh=0; tick(); }); return;
            }
            wanted=photos.size(); List<Bing.Photo> available=new ArrayList<>();
            // A valid feed is authoritative, even if every new JPEG subsequently fails.
            // Reconcile before downloading so old generations cannot consume disk indefinitely.
            post(() -> {
                if(requested.sourceKey().equals(config.sourceKey())) retainFeed(photos);
            });
            cache.commit(requested,photos,0);
            for(Bing.Photo p:photos) {
                if(stopped || !requested.sourceKey().equals(config.sourceKey())) break;
                try {
                    byte[] bytes;
                    try { bytes=cache.get(p); } catch(IOException damaged) { bytes=null; }
                    if(bytes==null) {
                        bytes=Bing.download(http,p,requested);
                        if(stopped) return;
                        cache.put(p,bytes);
                    }
                    available.add(p);
                } catch(IOException failed) { error=failed.getMessage(); }
            }
            if(stopped) return;
            if(!requested.sourceKey().equals(config.sourceKey())) {
                Cache.Snapshot committed=cache.load(requested);
                cache.prune(committed==null?Collections.emptyList():committed.photos);
                post(() -> { loading=false; nextRefresh=0; tick(); }); return;
            }
            result=readFrames(available);
            // Keep the full feed in the journal so an interrupted/partial refresh retries at restart.
            cache.commit(requested,photos,available.size()==wanted?System.currentTimeMillis():0);
        } catch(IOException|RuntimeException failed) { error=failed.getMessage(); }
        final List<Frame> ready=result; final int expected=wanted; final String problem=error;
        post(() -> {
            loading=false;
            if(!requested.sourceKey().equals(config.sourceKey())) { nextRefresh=0; tick(); return; }
            boolean success=ready!=null;
            if(success) install(ready);
            if(success && ready.size()==expected && problem==null) {
                failures=0; nextRefresh=now()+requested.hours*3600000L;
                status(texts.ready(ready.size())+(!persistent?" "+texts.get("memory"):storageProblem?" "+texts.get("storage"):""),!persistent || storageProblem);
                if(ready.isEmpty()) message(texts.get("empty"));
            } else {
                long retry=Math.min(30,1L<<Math.min(failures++,5)); nextRefresh=now()+retry*60000;
                diagnostic("Refresh incomplete: "+problem,null);
                status(texts.get("retry",retry),true);
                if(frames.isEmpty()) message(texts.get("unavailable"));
            }
        });
    }
    private void retainFeed(List<Bing.Photo> photos) {
        Map<String,Bing.Photo> keep=new HashMap<>();
        for(Bing.Photo photo:photos) keep.put(photo.key,photo);
        List<Frame> retained=new ArrayList<>();
        for(Frame frame:frames) if(keep.containsKey(frame.photo.key)) retained.add(new Frame(keep.get(frame.photo.key),frame.bytes));
        if(retained.size()!=frames.size()) install(retained);
    }
    private void install(List<Frame> updated) {
        frames=new ArrayList<>(updated);
        updateOrder();
        if(frames.isEmpty()) message(texts.get("waiting"));
        else render();
        resetTimer();
    }
    private void updateOrder() {
        List<String> keys=new ArrayList<>();
        for(int i=0;i<Math.min(frames.size(),config.count);i++) keys.add(frames.get(i).photo.key);
        order.update(keys,config.shuffle);
    }
    private void step(int direction) {
        if(order.step(direction)) render();
        resetTimer();
    }
    private void render() {
        int position=order.position();
        if(position<0 || position>=frames.size()) return;
        Frame f=frames.get(position);
        slides.show(f.photo,f.bytes,config);
        webChanged();
    }
    private void message(String text) {
        slides.message(text);
        webChanged();
    }
    private void webChanged() {
        webDirty=true;
        pendingHtml=null;
        flushWeb();
    }
    // Both renderers share KS's session budget. Only build the newest page, off the timer thread.
    private void flushWeb() {
        if(stopped || pendingWeb!=null || buildingWeb || !webDirty) return;
        Slides.Slide slide=slides.current();
        if(slide==null) return;
        // Don't encode a second image at each native transition. Catch up on exit or a mode switch.
        if(lastHtml!=null && slide.jpeg!=null && active && NATIVE_MODE.equals(view)) return;
        long delay=nextPublication-now();
        if(delay>0) { retryWeb(delay); return; }
        if(pendingHtml==null) {
            buildingWeb=true;
            webWorker.execute(() -> {
                String page;
                try { page=WebSlides.render(slide,shrinker); }
                catch(RuntimeException|OutOfMemoryError error) {
                    diagnostic("WebView photo conversion failed",error);
                    page=WebSlides.message(texts.get("decodeError"));
                }
                final String ready=page;
                post(() -> {
                    buildingWeb=false;
                    if(slides.current()==slide) pendingHtml=ready;
                    flushWeb();
                });
            });
            return;
        }
        if(!pendingHtml.equals(lastHtml)) {
            nextPublication=now()+300;
            try {
                host.publishScreensaver("bing",title("mode"),pendingHtml);
                lastHtml=pendingHtml;
            } catch(RuntimeException error) {
                diagnostic("Cannot publish WebView screensaver",error);
                retryWeb(1000);
                return;
            }
        }
        pendingHtml=null;
        webDirty=false;
    }
    private void retryWeb(long delay) {
        if(!stopped) pendingWeb=state.schedule(() -> {
            pendingWeb=null;
            flushWeb();
        },delay,TimeUnit.MILLISECONDS);
    }
    private String title(String name) { return texts.get(name)+(BuildIdentity.TEST?" (Test)":""); }
    // A new registration rebuilds the Android view. Only changing touch policy needs one.
    private void registerView() {
        if(stopped || pendingPublication!=null || Boolean.valueOf(config.touch()).equals(registeredTouch)) return;
        long delay=nextPublication-now();
        if(delay>0) { retryRegistration(delay); return; }
        nextPublication=now()+300;
        try {
            host.publishScreensaverView("bing_native",title("nativeMode"),slides,config.touch());
            registeredTouch=config.touch();
        } catch(RuntimeException|LinkageError error) {
            diagnostic("Cannot register native screensaver",error);
            status(texts.get("publishError"),true);
            retryRegistration(1000);
        }
    }
    private void retryRegistration(long delay) {
        if(!stopped) pendingPublication=state.schedule(() -> {
            pendingPublication=null;
            registerView();
        },delay,TimeUnit.MILLISECONDS);
    }
    private void diagnostic(String message,Throwable error) {
        if(stopped) return;
        try { host.log(message+(error==null?"":": "+error.getMessage())); } catch(RuntimeException ignored) { }
    }
    private void status(String text,boolean error) {
        if(stopped) return;
        try { host.status(text.length()>1000?text.substring(0,1000):text,error); } catch(RuntimeException ignored) { }
    }
    @Override public void stop() throws InterruptedException {
        stopped=true;
        if(state!=null) state.shutdownNow();
        if(io!=null) io.shutdownNow();
        if(webWorker!=null) webWorker.shutdownNow();
        if(slides!=null) slides.close();
        http.abort();
        // Stay under the KS callback deadline. Revoked host calls are also guarded above.
        if(state!=null) state.awaitTermination(500,TimeUnit.MILLISECONDS);
        // KS can clear or reuse the same storage as soon as stop succeeds.
        if(io!=null && !io.awaitTermination(1500,TimeUnit.MILLISECONDS))
            throw new IllegalStateException("Bing cache worker did not stop");
    }
}
