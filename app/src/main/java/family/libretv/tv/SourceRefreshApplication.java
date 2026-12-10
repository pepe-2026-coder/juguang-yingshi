package family.libretv.tv;

import android.app.*;
import android.os.*;
import java.util.concurrent.*;

/** Checks subscriptions on foreground entry; never schedules work while the app is closed. */
public final class SourceRefreshApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private int started;
    private boolean foreground;
    private final Runnable background=()->foreground=false;
    @Override public void onCreate(){super.onCreate();MainKt.registerSpatialContainer(this);registerActivityLifecycleCallbacks(this);}
    @Override public void onActivityStarted(Activity activity){
        started++;main.removeCallbacks(background);
        if(!foreground){
            foreground=true;SourceSubscriptions.beginOpen();
            worker.execute(()->{
                try{
                    SourceSubscriptions subs=new SourceSubscriptions(new LocalRepository(this));
                    subs.ensureDefault("https://raw.githubusercontent.com/haojun19980728-prog/libretv-source-list/main/libretv-sources.json");
                    subs.refresh(false);
                }catch(Exception ignored){/* Status retained per subscription. */}
            });
        }
    }
    @Override public void onActivityStopped(Activity activity){if(--started==0)main.postDelayed(background,1000);}
    @Override public void onActivityCreated(Activity activity,Bundle state){}
    @Override public void onActivityResumed(Activity activity){}
    @Override public void onActivityPaused(Activity activity){}
    @Override public void onActivitySaveInstanceState(Activity activity,Bundle state){}
    @Override public void onActivityDestroyed(Activity activity){}
}
