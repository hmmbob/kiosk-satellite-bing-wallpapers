// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;

final class PhotoBitmap {
    static Bitmap decode(byte[] jpeg) {
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,opts);
        if(opts.outWidth<=0 || opts.outHeight<=0 || opts.outWidth>8192 || opts.outHeight>8192)
            throw new IllegalArgumentException("Invalid image dimensions");
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while((long)opts.outWidth*opts.outHeight>2073600L*opts.inSampleSize*opts.inSampleSize)
            opts.inSampleSize*=2;
        Bitmap photo=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,opts);
        if(photo==null) throw new IllegalArgumentException("Cannot decode JPEG");
        return photo;
    }

    // Keep the downloaded bytes intact for native rendering. Only temporary bitmaps belong here.
    static byte[] shrink(byte[] original) {
        Bitmap bitmap=decode(original);
        try {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            for(int quality:new int[]{90,78,66,60,55,50}) {
                if(Thread.currentThread().isInterrupted()) throw new IllegalStateException("Stopped");
                if(quality<=66) {
                    Bitmap smaller=Bitmap.createScaledBitmap(bitmap,Math.max(1,bitmap.getWidth()*2/3),
                            Math.max(1,bitmap.getHeight()*2/3),true);
                    if(smaller!=bitmap) bitmap.recycle();
                    bitmap=smaller;
                }
                out.reset();
                if(bitmap.compress(Bitmap.CompressFormat.JPEG,quality,out) && out.size()<=WebSlides.MAX_JPEG)
                    return out.toByteArray();
            }
            throw new IllegalArgumentException("Unable to fit photo into WebView");
        } finally { bitmap.recycle(); }
    }
}
