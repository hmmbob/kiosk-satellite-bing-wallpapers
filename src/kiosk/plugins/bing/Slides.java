// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import android.content.Context;
import android.view.View;
import me.jxl.kiosk.plugins.KsTheme;
import me.jxl.kiosk.plugins.OverlayFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Session factory. A view can be recreated after rotation or while changing touch policy. */
final class Slides implements OverlayFactory {
    static final class Slide {
        final String text, key;
        final byte[] jpeg;
        final Config config;
        Slide(String message) { text=message; key=null; jpeg=null; config=null; }
        Slide(Bing.Photo photo,byte[] jpeg,Config config) {
            if(!Bing.jpeg(jpeg) || jpeg.length>Bing.MAX_IMAGE) throw new IllegalArgumentException("Invalid JPEG");
            this.jpeg=jpeg; this.config=config; key=photo.key;
            text=config.caption?photo.caption:"";
        }
    }
    private final IntConsumer step;
    private final Texts texts;
    private final List<SlideView> views=new ArrayList<>();
    private volatile Slide current;
    private boolean closed;

    Slides(IntConsumer step,Texts texts) { this.step=step; this.texts=texts; }
    Slide current() { return current; }
    void message(String text) { update(new Slide(text)); }
    void show(Bing.Photo photo,byte[] jpeg,Config config) { update(new Slide(photo,jpeg,config)); }
    private synchronized void update(Slide slide) {
        if(closed) return;
        current=slide;
        for(SlideView view:views) view.requestUpdate();
    }
    @Override public synchronized View create(Context context,KsTheme theme) {
        SlideView view=new SlideView(context,this,step,texts);
        if(closed) view.dispose();
        else { views.add(view); view.requestUpdate(); }
        return view;
    }
    @Override public synchronized void onDestroy(View view) {
        if(views.remove(view)) ((SlideView)view).dispose();
    }
    synchronized void close() {
        closed=true;
        current=null;
        for(SlideView view:views) view.requestDispose();
        views.clear();
    }
}
