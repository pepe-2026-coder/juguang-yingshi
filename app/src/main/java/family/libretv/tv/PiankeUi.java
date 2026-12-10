package family.libretv.tv;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.*;

/** Shared native presentation; no data, navigation or playback state lives here. */
final class PiankeUi {
    static final int PANEL=0xff2b4e70,CYAN=0xff2ad6fa,SECONDARY=0xffd3e5f3;
    static final int RADIUS=14;
    private static final int[] GLASS_BODY={0x6effffff,0x26ffffff},GLASS_SHEEN={0x5cffffff,0x00ffffff};
    private static final int[] HOVER_BODY={0x8a7fe9ff,0x3dffffff},HOVER_SHEEN={0x66ffffff,0x00ffffff};
    private static final int[] FOCUS_BODY={0xa63ad8fb,0x4d1b86ad},FOCUS_SHEEN={0x73ffffff,0x00ffffff};
    private static final int[] PRIMARY_BODY={0xff1693bd,0xff0c6c8f},PRIMARY_SHEEN={0x4dffffff,0x00ffffff};

    // PICO draws its own rectangular hover highlight on the view's render node; the SDK only exposes
    // a Compose-side opt-out. Turn it off per view so the rounded glass states below own the highlight.
    private static final java.lang.reflect.Field RENDER_NODE;
    private static final java.lang.reflect.Method HOVER_OFF;
    static {
        java.lang.reflect.Field field=null; java.lang.reflect.Method method=null;
        try {
            field=View.class.getDeclaredField("mRenderNode"); field.setAccessible(true);
            method=Class.forName("android.graphics.SpaceRenderNode")
                    .getDeclaredMethod("setSpatialHoverDisabled",android.graphics.RenderNode.class,boolean.class);
            method.setAccessible(true);
        } catch (Throwable ignored) { }
        RENDER_NODE=field; HOVER_OFF=method;
        android.util.Log.i("PiankeUi","system hover opt-out "+(method==null?"unavailable":"ready"));
    }
    private static boolean hoverLogged;
    private static void disableSystemHover(View view){
        if(RENDER_NODE==null||HOVER_OFF==null)return;
        try {
            Object node=RENDER_NODE.get(view);
            if(node!=null)HOVER_OFF.invoke(null,node,true);
            if(!hoverLogged){hoverLogged=true;android.util.Log.i("PiankeUi","system hover disabled on "+view.getClass().getSimpleName());}
        } catch (Throwable t) {
            if(!hoverLogged){hoverLogged=true;android.util.Log.w("PiankeUi","system hover opt-out failed: "+t);}
        }
    }

    static int dp(Context c,int n){return Math.round(n*c.getResources().getDisplayMetrics().density);}

    /** Frosted slab: translucent body, top sheen and a hairline edge, so the backdrop shows through. */
    private static android.graphics.drawable.Drawable slab(Context c,int radius,int[] body,int[] sheen,int edge,int width){
        GradientDrawable fill=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,body);
        fill.setCornerRadius(dp(c,radius));fill.setStroke(dp(c,width),edge);
        GradientDrawable highlight=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,sheen);
        highlight.setCornerRadius(dp(c,radius));
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{fill,highlight});
    }
    private static android.graphics.drawable.Drawable glass(Context c,int radius){
        return slab(c,radius,GLASS_BODY,GLASS_SHEEN,0x9affffff,1);
    }
    private static android.graphics.drawable.Drawable glassHover(Context c,int radius){
        return slab(c,radius,HOVER_BODY,HOVER_SHEEN,0xd0ffffff,1);
    }
    private static android.graphics.drawable.Drawable glassFocus(Context c,int radius){
        return slab(c,radius,FOCUS_BODY,FOCUS_SHEEN,0xffe6fbff,2);
    }
    private static android.graphics.drawable.Drawable primary(Context c,int radius){
        return slab(c,radius,PRIMARY_BODY,PRIMARY_SHEEN,0xff9aecff,1);
    }

    static GradientDrawable surface(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}

    /** Focus ring drawn over the content; transparent when idle so it never squares off the rounded body. */
    static StateListDrawable ring(Context c,int radius){
        StateListDrawable states=new StateListDrawable();
        GradientDrawable hover=new GradientDrawable();hover.setColor(0x00000000);hover.setCornerRadius(dp(c,radius));hover.setStroke(dp(c,1),0xb3ffffff);
        GradientDrawable focused=new GradientDrawable();focused.setColor(0x00000000);focused.setCornerRadius(dp(c,radius));focused.setStroke(dp(c,3),0xffe0f8ff);
        states.addState(new int[]{android.R.attr.state_focused},focused);
        states.addState(new int[]{android.R.attr.state_hovered},hover);
        states.addState(new int[]{},surface(c,0x00000000,radius));return states;
    }

    /** Gaze hover and d-pad focus both follow the rounded shape, including the system-drawn highlight. */
    static void roundOutline(View view,int radius){
        final float r=dp(view.getContext(),radius);
        view.setOutlineProvider(new ViewOutlineProvider(){
            @Override public void getOutline(View target,Outline outline){outline.setRoundRect(0,0,target.getWidth(),target.getHeight(),r);}
        });
        view.invalidateOutline();
        disableSystemHover(view);
    }

    static StateListDrawable glassStates(Context c,int radius){
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},glassFocus(c,radius));
        states.addState(new int[]{android.R.attr.state_focused},glassFocus(c,radius));
        states.addState(new int[]{android.R.attr.state_hovered},glassHover(c,radius));
        states.addState(new int[]{},glass(c,radius));return states;
    }

    static StateListDrawable focus(Context c,boolean isPrimary){
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},glassFocus(c,RADIUS));
        states.addState(new int[]{android.R.attr.state_focused},glassFocus(c,RADIUS));
        states.addState(new int[]{android.R.attr.state_hovered},glassHover(c,RADIUS));
        states.addState(new int[]{},isPrimary?primary(c,RADIUS):glass(c,RADIUS));return states;
    }

    /** Backdrop for full-screen pages: airy blue wash with a cyan bloom behind the content. */
    static android.graphics.drawable.Drawable backdrop(Context c){
        GradientDrawable base=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xff2a5680,0xff1d3f5f,0xff17304a});
        GradientDrawable bloom=new GradientDrawable();bloom.setGradientType(GradientDrawable.RADIAL_GRADIENT);bloom.setGradientCenter(0.5f,0f);bloom.setGradientRadius(dp(c,560));bloom.setColors(new int[]{0x5c2ad6fa,0x1f2ad6fa,0x002ad6fa});
        GradientDrawable corner=new GradientDrawable();corner.setGradientType(GradientDrawable.RADIAL_GRADIENT);corner.setGradientCenter(1f,1f);corner.setGradientRadius(dp(c,460));corner.setColors(new int[]{0x3a7cf7e8,0x007cf7e8});
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{base,bloom,corner});
    }

    static ImageView brand(Context c,int width,int height){ImageView v=new ImageView(c);v.setImageResource(R.drawable.juguang_mark);v.setScaleType(ImageView.ScaleType.FIT_CENTER);v.setContentDescription("聚光影视");v.setLayoutParams(new LinearLayout.LayoutParams(dp(c,Math.min(width,height)),dp(c,Math.min(width,height))));return v;}
    private PiankeUi(){}
}
