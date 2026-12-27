// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

/** One horizontal step on release, independent of swipe speed. */
final class Swipe {
    private final float threshold;
    private float startX, startY;
    private boolean tracking;

    Swipe(float density) { threshold=48*density; }
    void start(float x,float y) { startX=x; startY=y; tracking=true; }
    void cancel() { tracking=false; }
    int finish(float x,float y) {
        if(!tracking) return 0;
        tracking=false;
        float dx=x-startX, dy=y-startY;
        if(Math.abs(dx)<threshold || Math.abs(dx)<1.5f*Math.abs(dy)) return 0;
        return dx<0?1:-1;
    }
}
