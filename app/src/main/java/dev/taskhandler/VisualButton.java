package dev.taskhandler;

import android.graphics.*;
import java.util.Locale;

/** Matches the localized Upload label inside a filled button on the same row as Cancel. */
final class VisualButton {
    private static final int W=64,H=24;
    private static int diff(int a,int b) {
        int red=Math.abs(Color.red(a)-Color.red(b)),green=Math.abs(Color.green(a)-Color.green(b));
        return Math.max(Math.max(red,green),Math.abs(Color.blue(a)-Color.blue(b)));
    }
    private static boolean[] mask(Bitmap image,Rect bounds,int bg) {
        boolean[] bits=new boolean[W*H];
        for (int y=0;y<H;y++) for (int x=0;x<W;x++) {
            int px=bounds.left+(2*x+1)*bounds.width()/(2*W), py=bounds.top+(2*y+1)*bounds.height()/(2*H);
            bits[y*W+x]=diff(image.getPixel(px,py),bg)>62;
        }
        return bits;
    }
    private static Rect ink(Bitmap image,Rect box,int bg) {
        Rect r=new Rect(box.right,box.bottom,box.left,box.top);
        for (int y=box.top;y<box.bottom;y++) for (int x=box.left;x<box.right;x++) {
            if (diff(image.getPixel(x,y),bg)<=62) continue;
            r.left=Math.min(r.left,x); r.right=Math.max(r.right,x+1);
            r.top=Math.min(r.top,y); r.bottom=Math.max(r.bottom,y+1);
        }
        return r;
    }
    private static double score(boolean[] actual,Rect bounds,String word,String face) {
        if (word.isEmpty() || word.length()>48) return 0;
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG); p.setTextSize(40); p.setTypeface(Typeface.create(face,Typeface.NORMAL));
        Rect size=new Rect(); p.getTextBounds(word,0,word.length(),size);
        if (size.isEmpty()) return 0;
        float ratio=(float)bounds.width()*size.height()/(bounds.height()*size.width());
        if (ratio<0.82 || ratio>1.22) return 0;
        Bitmap bmp=Bitmap.createBitmap(size.width()+8,size.height()+8,Bitmap.Config.ARGB_8888);
        try {
            bmp.eraseColor(Color.BLACK); p.setColor(Color.WHITE); new Canvas(bmp).drawText(word,4-size.left,4-size.top,p);
            Rect tight=ink(bmp,new Rect(0,0,bmp.getWidth(),bmp.getHeight()),Color.BLACK);
            if (tight.isEmpty()) return 0;
            boolean[] reference=mask(bmp,tight,Color.BLACK);
            int both=0,total=0;
            for (int i=0;i<actual.length;i++) {
                if (actual[i]) total++; if (reference[i]) total++; if (actual[i] && reference[i]) both++;
            }
            return total==0 ? 0 : 2.0*both/total;
        } finally { bmp.recycle(); }
    }
    static Point locate(Bitmap band,Rect cancel,String upload,String cancelText,Locale locale) {
        if (cancel.width()<12 || cancel.height()<10 || cancel.top<0 || cancel.bottom>band.getHeight()) return null;
        int y=cancel.top+cancel.height()/4, width=band.getWidth();
        int cancelColor=band.getPixel(cancel.centerX(),Math.max(cancel.top,cancel.top+cancel.height()/6));
        Point match=null;
        for (int x=0;x<width;) {
            int begin=x,bg=band.getPixel(x++,y);
            while (x<width && diff(bg,band.getPixel(x,y))<20) x++;
            int len=x-begin;
            if (diff(cancelColor,bg)>38 || len<cancel.width()*0.45 || len>cancel.width()*2.15 || begin<cancel.right && x>cancel.left) continue;
            Rect box=new Rect(begin+len/10,cancel.top+cancel.height()/7,x-len/10,cancel.bottom-cancel.height()/7);
            if (box.isEmpty()) continue;
            Rect letters=ink(band,box,bg);
            if (letters.isEmpty() || letters.height()<5 || letters.width()<8 ||
                letters.left<=box.left || letters.right>=box.right || letters.top<=box.top || letters.bottom>=box.bottom) continue;
            boolean[] bits=mask(band,letters,bg); double positive=0,negative=0;
            for (String face:new String[]{"sans-serif","sans-serif-medium"}) {
                for (String word:new String[]{upload,upload.toUpperCase(locale)}) positive=Math.max(positive,score(bits,letters,word,face));
                for (String word:new String[]{cancelText,cancelText.toUpperCase(locale)}) negative=Math.max(negative,score(bits,letters,word,face));
            }
            if (positive<0.73 || positive-negative<0.12) continue;
            if (match!=null) return null;
            match=new Point(letters.centerX(),letters.centerY());
        }
        return match;
    }
}
