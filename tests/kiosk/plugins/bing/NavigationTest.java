// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import java.nio.file.Path;
import java.util.*;
import static kiosk.plugins.bing.PluginTest.*;

final class NavigationTest {
    static void run(Path temp) throws Exception {
        order();
        gestures();
        controls(temp);
        legacy(temp);
        failedSubscription(temp);
    }

    private static void order() {
        PhotoOrder order=new PhotoOrder();
        check(!order.step(-1) && !order.step(1) && order.position()==-1,"empty feed");
        order.update(Collections.singletonList("a"),true);
        check(!order.step(1) && !order.step(-1) && order.position()==0,"single photo");
        List<String> keys=Arrays.asList("a","b","c");
        order.update(keys,true);
        check(!order.step(-1),"no invented random history");
        order.step(1);
        int second=order.position();
        order.step(1);
        int third=order.position();
        check(second!=0 && third!=0 && second!=third,"one pass without repeats");
        check(order.step(-1) && order.position()==second,"previous in random order");
        check(order.step(-1) && order.position()==0 && !order.step(-1),"oldest visited photo");
        check(order.step(1) && order.position()==second,"replay first forward step");
        order.update(Arrays.asList(keys.get(third),keys.get(second),"a"),true);
        check(order.step(1) && order.position()==0,"forward history uses keys across reorder");
        order.update(Arrays.asList("a",keys.get(third)),true);
        check(order.position()==1 && order.step(-1) && order.position()==0,"skip removed photo");
        order.update(keys,false);
        check(order.step(-1) && order.position()==2,"wrap to last");
        check(order.step(1) && order.position()==0,"wrap to first");
        order.update(keys,true);
        check(!order.step(-1),"order change starts fresh history");
        for(int i=0;i<100;i++) order.step(1);
        int steps=0;
        while(order.step(-1)) steps++;
        check(steps==64,"bounded random history");
        order.update(Collections.emptyList(),true);
        order.update(keys,true);
        check(!order.step(-1),"empty feed clears history");
    }

    private static void gestures() {
        Swipe swipe=new Swipe(2);
        swipe.start(120,50);
        check(swipe.finish(20,40)==1 && swipe.finish(20,40)==0,"left advances once");
        swipe.start(0,0);
        check(swipe.finish(96,10)==-1,"right goes back at 48 dp");
        swipe.start(0,0);
        check(swipe.finish(95,0)==0,"short drag ignored");
        swipe.start(0,0);
        check(swipe.finish(100,100)==0,"diagonal ignored");
        swipe.start(0,0);
        check(swipe.finish(5,300)==0,"vertical ignored");
        swipe.start(0,0);
        swipe.cancel();
        check(swipe.finish(150,0)==0,"cancelled or multi-touch gesture ignored");
    }

    private static void controls(Path temp) throws Exception {
        FakeHttp network=new FakeHttp();
        Host host=new Host(temp.resolve("navigation"));
        BingPlugin plugin=new BingPlugin(network);
        plugin.start(host,settings("count",3,"swipe",true));
        try {
            await(()->host.status.contains("3 photos available"),"navigation ready");
            check(host.touch && !host.current().config.tapNext,"swipe alone requests touch");
            String first=host.last();
            plugin.onEvent("ks.screensaver.view",settings("view",BingPlugin.MODE));
            plugin.onEvent("ks.screensaver.slide",settings("direction","next"));
            await(()->!first.equals(host.last()) && host.html.contains(WebSlides.base64(host.current().jpeg)),"WebView next event");
            String second=host.last();
            plugin.onEvent("ks.screensaver.view",settings("view",BingPlugin.NATIVE_MODE));
            plugin.onEvent("ks.screensaver.slide",settings("direction","previous"));
            await(()->first.equals(host.last()),"native previous event");
            plugin.execute("previous",settings());
            await(()->!first.equals(host.last()) && !second.equals(host.last()),"previous command wraps");
            plugin.onEvent("ks.screensaver.slide",settings("direction","unsupported"));
            plugin.onEvent("ks.screensaver.slide",settings());
            plugin.configure(settings("count",3,"tapNext",true,"swipe",true));
            await(()->host.current().config.tapNext,"both enabled");
            check(!first.equals(host.last()) && !second.equals(host.last()),"unknown events ignored");
            check(host.registrations==1,"switching between touch modes reuses the factory");
            plugin.onEvent("ks.screensaver.slide",settings("direction","next"));
            plugin.onEvent("ks.screensaver.slide",settings("direction","next"));
            await(()->second.equals(host.last()),"rapid events each step once");
            plugin.configure(settings("count",3,"order","Shuffle"));
            await(()->!host.touch && host.current().config.shuffle,"disable touch and change order");
            plugin.execute("next",settings());
            await(()->!second.equals(host.last()),"random next");
            String later=host.last();
            plugin.configure(settings("count",3,"order","Shuffle","caption",true));
            plugin.onEvent("ks.screensaver.slide",settings("direction","previous"));
            await(()->second.equals(host.last()),"history survives appearance changes");
            plugin.execute("next",settings());
            await(()->later.equals(host.last()),"shared command and event history");
            check(network.images.get()==3 && network.archives.get()==1,"navigation uses cached photos");
        } finally { plugin.stop(); }
    }

    private static void failedSubscription(Path temp) throws Exception {
        Host host=new Host(temp.resolve("subscription-error")) {
            @Override public void subscribe(String name) {
                if("screensaver.slide".equals(name)) throw new IllegalStateException("Unavailable");
                super.subscribe(name);
            }
        };
        BingPlugin plugin=new BingPlugin(new FakeHttp());
        plugin.start(host,settings("count",3));
        try {
            await(()->host.hasPhoto() && host.html.contains("data:image/jpeg"),"optional subscription failure does not block startup");
        } finally { plugin.stop(); }
    }

    private static void legacy(Path temp) throws Exception {
        Host host=new Host(temp.resolve("legacy")) {
            @Override public void subscribe(String name) {
                if("screensaver.slide".equals(name)) throw new IllegalArgumentException("Unknown KS event");
                super.subscribe(name);
            }
        };
        BingPlugin plugin=new BingPlugin(new FakeHttp());
        plugin.start(host,settings("count",3,"tapNext",true));
        try {
            await(()->host.status.contains("3 photos available") && host.html.contains("data:image/jpeg"),"legacy startup");
            check(host.subscriptions.size()==3 && host.touch && !host.current().config.swipe,"legacy subscriptions and tap setting");
            String first=host.last();
            plugin.execute("next",settings());
            await(()->!first.equals(host.last()),"legacy next");
            plugin.execute("previous",settings());
            await(()->first.equals(host.last()),"legacy previous");
        } finally { plugin.stop(); }
    }
}
