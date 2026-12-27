// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

/** Created and disposed by KS on the UI thread. Only the visible view decodes JPEGs. */
final class SlideView extends FrameLayout {
    private final Slides slides;
    private final Texts texts;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService decoder=Executors.newSingleThreadExecutor(r -> new Thread(r,"bing-decode"));
    private final Runnable refresh=this::refresh;
    private final TextView label, hint;
    private final GestureDetector taps;
    private final Swipe swipe;
    private final IntConsumer step;
    private final Runnable hideHint;
    private boolean disposed, tapNext, swipeEnabled;
    private Slides.Slide pending;
    private FrameLayout layer;
    private String key;

    SlideView(Context context,Slides slides,IntConsumer step,Texts texts) {
        super(context);
        this.slides=slides; this.texts=texts; this.step=step;
        swipe=new Swipe(getResources().getDisplayMetrics().density);
        setBackgroundColor(Color.BLACK);
        label=label(16);
        hint=label(14);
        hideHint=() -> hint.setVisibility(GONE);
        addView(label,new LayoutParams(MATCH,WRAP,Gravity.BOTTOM));
        addView(hint,new LayoutParams(WRAP,WRAP,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        setOnClickListener(v -> { if(tapNext && !disposed) step.accept(1); });
        taps=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { return performClick(); }
        });
    }
    private static final int MATCH=LayoutParams.MATCH_PARENT, WRAP=LayoutParams.WRAP_CONTENT;
    private TextView label(int size) {
        TextView v=new TextView(getContext());
        int pad=Math.round(10*getResources().getDisplayMetrics().density);
        v.setPadding(pad,pad,pad,pad);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(Color.WHITE);
        v.setTextSize(size);
        v.setBackgroundColor(0x99000000);
        v.setVisibility(GONE);
        return v;
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if(disposed || (!tapNext && !swipeEnabled)) return false;
        if(swipeEnabled) {
            switch(event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    swipe.start(event.getX(),event.getY());
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    swipe.cancel();
                    break;
                case MotionEvent.ACTION_UP:
                    int direction=swipe.finish(event.getX(),event.getY());
                    if(direction!=0) {
                        // Even a swipe delivered without MOVE must not also trigger a tap.
                        if(tapNext) {
                            MotionEvent cancel=MotionEvent.obtain(event);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            taps.onTouchEvent(cancel);
                            cancel.recycle();
                        }
                        step.accept(direction);
                        return true;
                    }
                    break;
            }
        }
        if(tapNext) taps.onTouchEvent(event);
        return true;
    }
    void requestUpdate() {
        main.removeCallbacks(refresh);
        main.post(refresh);
    }
    private void refresh() {
        Slides.Slide slide=slides.current();
        if(disposed || slide==null || pending==slide) return;
        pending=slide;
        if(slide.jpeg==null) { message(slide.text); return; }
        if(tapNext!=slide.config.tapNext || swipeEnabled!=slide.config.swipe) {
            tapNext=slide.config.tapNext;
            swipeEnabled=slide.config.swipe;
            swipe.cancel();
            main.removeCallbacks(hideHint);
            hint.setVisibility(slide.config.touch()?VISIBLE:GONE);
            if(slide.config.touch()) {
                hint.setText(texts.get(swipeEnabled?(tapNext?"bothHint":"swipeHint"):"hint"));
                main.postDelayed(hideHint,5000);
            }
        }
        decoder.execute(() -> {
            if(slides.current()!=slide) return;
            try {
                Bitmap photo=PhotoBitmap.decode(slide.jpeg);
                Bitmap back=slide.config.blurredBackground?blurred(photo):null;
                if(slides.current()==slide) main.post(() -> {
                    if(!disposed && slides.current()==slide) display(slide,photo,back);
                });
            } catch(RuntimeException|OutOfMemoryError error) {
                main.post(() -> {
                    if(!disposed && slides.current()==slide) message(texts.get("decodeError"));
                });
            }
        });
    }
    // Blur a thumbnail off the UI thread. No RenderEffect dependency on Android 7/8.
    private static Bitmap blurred(Bitmap photo) {
        float scale=96f/Math.max(photo.getWidth(),photo.getHeight());
        int w=Math.max(1,Math.round(photo.getWidth()*scale));
        int h=Math.max(1,Math.round(photo.getHeight()*scale));
        Bitmap small=Bitmap.createScaledBitmap(photo,w,h,true);
        int[] pixels=new int[w*h], temp=new int[w*h];
        small.getPixels(pixels,0,w,0,0,w,h);
        for(int pass=0;pass<2;pass++) {
            blur(pixels,temp,w,h,1,w);
            blur(temp,pixels,h,w,w,1);
        }
        return Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
    }
    private static void blur(int[] in,int[] out,int width,int height,int step,int stride) {
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            int r=0,g=0,b=0;
            for(int k=-2;k<=2;k++) {
                int c=in[y*stride+Math.min(width-1,Math.max(0,x+k))*step];
                r+=(c>>16)&255; g+=(c>>8)&255; b+=c&255;
            }
            out[y*stride+x*step]=Color.rgb(r/5,g/5,b/5);
        }
    }
    private ImageView image(Bitmap bitmap,boolean contain) {
        ImageView v=new ImageView(getContext());
        v.setScaleType(contain?ImageView.ScaleType.FIT_CENTER:ImageView.ScaleType.CENTER_CROP);
        v.setImageBitmap(bitmap);
        return v;
    }
    private void display(Slides.Slide slide,Bitmap photo,Bitmap back) {
        finishFade();
        FrameLayout old=layer;
        layer=new FrameLayout(getContext());
        layer.setBackgroundColor(Color.BLACK);
        if(back!=null) {
            ImageView bg=image(back,false);
            bg.setAlpha(.7f);
            layer.addView(bg,MATCH,MATCH);
        }
        layer.addView(image(photo,slide.config.contain),MATCH,MATCH);
        addView(layer,old==null?0:1,new LayoutParams(MATCH,MATCH));
        if(old!=null) {
            if(slide.config.fade && !slide.key.equals(key)) {
                layer.setAlpha(0f);
                layer.animate().alpha(1f).setDuration(600).withEndAction(() -> removeView(old)).start();
            } else removeView(old);
        }
        key=slide.key;
        caption(slide.text,Gravity.BOTTOM);
    }
    private void caption(String text,int gravity) {
        label.setLayoutParams(new LayoutParams(MATCH,WRAP,gravity));
        label.setText(text);
        label.setVisibility(text.isEmpty()?GONE:VISIBLE);
    }
    private void finishFade() {
        if(layer==null) return;
        layer.animate().cancel();
        layer.setAlpha(1f);
        if(getChildAt(0)!=layer) removeViewAt(0);
    }
    private void message(String text) {
        finishFade();
        if(layer!=null) removeView(layer);
        layer=null; key=null;
        caption(text,Gravity.CENTER);
    }
    void requestDispose() { main.post(this::dispose); }
    void dispose() {
        if(disposed) return;
        disposed=true;
        swipe.cancel();
        main.removeCallbacksAndMessages(null);
        decoder.shutdownNow();
        finishFade();
        removeAllViews();
        layer=null; pending=null;
    }
}
