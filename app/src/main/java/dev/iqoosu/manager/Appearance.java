package dev.iqoosu.manager;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;

/** Local-only appearance preferences; independent of root availability. */
final class Appearance {
    static final int DEFAULT_ACCENT=0xffd6bcfa, BG=0xff111017;
    private static Bitmap cached;
    private static long stamp;
    static SharedPreferences prefs(Context c){
        SharedPreferences p=c.getSharedPreferences("appearance",Context.MODE_PRIVATE);
        if(!p.getBoolean("adjustable_glass_v1",false)){
            SharedPreferences.Editor e=p.edit().putBoolean("adjustable_glass_v1",true);
            // Ease the previous build's imposed defaults; retain customized values.
            if(p.getBoolean("compact_glass_v1",false)){
                if(p.getInt("tint",55)==76)e.putInt("tint",55);
                if(p.getInt("opacity",78)==94)e.putInt("opacity",78);
            }
            e.apply();
        }
        if(!p.getBoolean("dark_dialogs_v1",false))p.edit().putBoolean("dark_dialogs_v1",true).putInt("dialog_opacity",100).apply();
        if(!p.getBoolean("calm_ui_v1",false))p.edit().remove("tint").remove("opacity").remove("control_opacity").putBoolean("calm_ui_v1",true).apply();
        if(!p.getBoolean("calm_ui_v2",false))p.edit().remove("tint").remove("opacity").putBoolean("calm_ui_v2",true).apply();
        return p;
    }
    static File photo(Context c){return new File(c.getFilesDir(),"appearance-background.jpg");}
    static boolean hasPhoto(Context c){return photo(c).isFile();}
    static int tint(Context c){return percent(c,"tint",72);}
    static int opacity(Context c){return percent(c,"opacity",88);}
    static int percent(Context c,String key,int fallback){return Math.max(0,Math.min(100,prefs(c).getInt(key,fallback)));}
    static int control(Context c,int color){return alpha(color,percent(c,"control_opacity",100));}
    static int dialog(Context c,int color){return alpha(color,percent(c,"dialog_opacity",100));}
    static int alpha(int color,int percent){return (Math.round(percent*2.55f)<<24)|(color&0xffffff);}
    static int accent(Context c){return readable(prefs(c).getInt("accent",DEFAULT_ACCENT));}
    static int panel(Context c,int color){return (Math.round(opacity(c)*2.55f)<<24)|(color&0xffffff);}
    static int readable(int color){
        // Keep accent labels legible against the darkest app surfaces.
        int r=Color.red(color),g=Color.green(color),b=Color.blue(color);
        while(luminance(r,g,b)<.36 && (r<255||g<255||b<255)){r=Math.min(255,r+2);g=Math.min(255,g+2);b=Math.min(255,b+2);}
        return Color.rgb(r,g,b);
    }
    private static double channel(int c){double n=c/255.;return n<=.04045?n/12.92:Math.pow((n+.055)/1.055,2.4);}
    private static double luminance(int r,int g,int b){return .2126*channel(r)+.7152*channel(g)+.0722*channel(b);}
    static synchronized Drawable background(Context c){
        File f=photo(c);
        if(!f.isFile())return new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,new int[]{0xff1b1723,0xff111017,0xff111017});
        if(cached==null||stamp!=f.lastModified()){
            BitmapFactory.Options o=new BitmapFactory.Options();o.inPreferredConfig=Bitmap.Config.RGB_565;
            cached=BitmapFactory.decodeFile(f.getPath(),o);stamp=f.lastModified();
        }
        if(cached==null)return new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,new int[]{0xff1b1723,0xff111017,0xff111017});
        final Bitmap bitmap=cached;final int shade=Math.round(tint(c)*2.55f);
        return new Drawable(){
            final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
            public void draw(Canvas canvas){
                Rect b=getBounds();float scale=Math.max(b.width()/(float)bitmap.getWidth(),b.height()/(float)bitmap.getHeight());
                float w=bitmap.getWidth()*scale,h=bitmap.getHeight()*scale;
                RectF dst=new RectF(b.centerX()-w/2,b.centerY()-h/2,b.centerX()+w/2,b.centerY()+h/2);
                canvas.save();canvas.clipRect(b);canvas.drawColor(BG);canvas.drawBitmap(bitmap,null,dst,paint);canvas.drawColor(Color.argb(shade,0,0,0));canvas.restore();
            }
            public void setAlpha(int alpha){} public void setColorFilter(ColorFilter filter){} public int getOpacity(){return PixelFormat.OPAQUE;}
        };
    }
    static void importPhoto(Context c,Uri uri)throws IOException{
        File temp=File.createTempFile("appearance-import-",".img",c.getCacheDir());
        Bitmap bitmap=null;
        try{
            try(InputStream in=c.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                if(in==null)throw new IOException("Cannot open this image");
                byte[] buf=new byte[16384];int n,total=0;
                while((n=in.read(buf))!=-1){total+=n;if(total>25*1024*1024)throw new IOException("Choose an image smaller than 25 MiB");out.write(buf,0,n);}
            }
            bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(temp),(decoder,info,source)->{
                int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                if(w<=0||h<=0||(long)w*h>120000000L)throw new IllegalArgumentException("Image dimensions are too large");
                float scale=Math.min(1f,1920f/Math.max(w,h));
                decoder.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            AtomicFile dest=new AtomicFile(photo(c));FileOutputStream out=null;
            try{out=dest.startWrite();if(!bitmap.compress(Bitmap.CompressFormat.JPEG,90,out))throw new IOException("Could not save image");dest.finishWrite(out);}
            catch(Exception e){if(out!=null)dest.failWrite(out);throw e;}
            synchronized(Appearance.class){cached=null;stamp=0;}
        }catch(RuntimeException e){throw new IOException("This image could not be decoded",e);}
        finally{temp.delete();if(bitmap!=null)bitmap.recycle();}
    }
    static synchronized void removePhoto(Context c){new AtomicFile(photo(c)).delete();cached=null;stamp=0;}
}
