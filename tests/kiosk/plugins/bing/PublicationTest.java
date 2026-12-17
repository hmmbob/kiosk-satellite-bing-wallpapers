// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import static kiosk.plugins.bing.PluginTest.*;

final class PublicationTest {
    static final class StrictHost extends Host {
        final Deque<Long> calls=new ArrayDeque<>();
        volatile int rejected;
        volatile boolean rejectOnce, rejectWeb;
        StrictHost(Path path) throws IOException { super(path); }
        @Override public synchronized void publishScreensaverView(String key,String title,me.jxl.kiosk.plugins.OverlayFactory factory,boolean touch) {
            budget();
            if(rejectOnce) { rejectOnce=false; throw new IllegalStateException("Temporary host failure"); }
            super.publishScreensaverView(key,title,factory,touch);
        }
        @Override public synchronized void publishScreensaver(String key,String title,String page) {
            budget();
            if(rejectWeb) { rejectWeb=false; throw new IllegalStateException("Temporary HTML failure"); }
            super.publishScreensaver(key,title,page);
        }
        private void budget() {
            long time=System.nanoTime();
            while(!calls.isEmpty() && time-calls.peekFirst()>=1000000000L) calls.removeFirst();
            if(calls.size()>=4) { rejected++; throw new IllegalStateException("Too many updates"); }
            calls.addLast(time);
        }
    }
    static void run(Path temp) throws Exception {
        StrictHost host=new StrictHost(temp.resolve("pacing")); BingPlugin plugin=new BingPlugin(new FakeHttp());
        plugin.start(host,settings("count",3));
        try {
            await(()->host.status.contains("3 photos available"),"publication test ready");
            plugin.onEvent("ks.screensaver.state",settings("active",false));
            for(int i=0;i<24;i++) {
                plugin.execute("next",settings());
                plugin.configure(settings("count",3,"fit",i%2==0?"Fill screen":"Whole image"));
            }
            plugin.configure(settings("count",3,"fit","Whole image","caption",true));
            await(()->host.current().config.contain && host.current().text.contains("<credit>"),"burst applies final appearance");
            check(host.registrations==1 && !host.touch,"slide changes reuse factory");
            await(()->host.html.contains("object-fit:contain") && host.html.contains("&lt;credit&gt;"),"last HTML wins");
            host.rejectWeb=true;
            host.rejectOnce=true;
            plugin.configure(settings("count",3,"tapNext",true,"fade",false));
            await(()->host.touch && !host.current().config.fade,"failed native registration retries");
            await(()->host.html.contains("object-fit:cover") && !host.html.contains("&lt;credit&gt;"),"failed web publication retries");
            for(int i=0;i<24;i++) plugin.configure(settings("count",3,"tapNext",i%2==1));
            plugin.configure(settings("count",3,"tapNext",false));
            await(()->!host.touch,"last touch policy wins");
            check(host.rejected==0,"touch changes stay within host limit");
        } finally { plugin.stop(); }
    }
}
