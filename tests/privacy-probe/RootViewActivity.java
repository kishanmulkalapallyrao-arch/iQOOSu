package dev.iqoosu.probe;

import android.content.*;
import android.os.*;
import org.json.JSONObject;

public final class RootViewActivity extends android.app.Activity {
    private ServiceConnection connection,isolatedConnection;
    private final JSONObject report=new JSONObject();
    private void publish() {
        if(!report.has("error") && (!report.has("child") || !report.has("isolated")))return;
        try(java.io.FileOutputStream out=openFileOutput("root-view.json",MODE_PRIVATE)) {
            report.put("main",new JSONObject(MountSnapshot.capture()));
            out.write(report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch(Exception e) {android.util.Log.e("IQOOSuProbe","Root view report failed",e);}
    }
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        android.widget.TextView label=new android.widget.TextView(this);
        label.setText("IQOOSu app-zygote mount verification");setContentView(label);
        connection=new ServiceConnection() {
            public void onServiceDisconnected(ComponentName n) {}
            public void onServiceConnected(ComponentName n,IBinder binder) {
                Parcel data=Parcel.obtain(),reply=Parcel.obtain();
                try {
                    if(!binder.transact(1,data,reply,0))throw new IllegalStateException("Carrier transaction failed");
                    String preload=reply.readString();
                    if(preload==null)throw new IllegalStateException("App-zygote preload did not run");
                    report.put("preload",new JSONObject(preload));
                    report.put("child",new JSONObject(reply.readString()));
                } catch(Exception e) {try {report.put("error",e.toString());}catch(Exception ignored){}}
                finally {data.recycle();reply.recycle();}
                publish();
            }
        };
        if(!bindService(new Intent(this,MountCarrier.class),connection,BIND_AUTO_CREATE))
            throw new IllegalStateException("Cannot bind app-zygote carrier");
        isolatedConnection=new ServiceConnection() {
            public void onServiceDisconnected(ComponentName n) {}
            public void onServiceConnected(ComponentName n,IBinder binder) {
                Parcel data=Parcel.obtain(),reply=Parcel.obtain();
                try {
                    if(!binder.transact(1,data,reply,0))throw new IllegalStateException("Isolated transaction failed");
                    report.put("isolated",new JSONObject(reply.readString()));
                }catch(Exception e){try{report.put("error",e.toString());}catch(Exception ignored){}}
                finally{data.recycle();reply.recycle();}
                publish();
            }
        };
        if(!bindService(new Intent(this,IsolatedMountCarrier.class),isolatedConnection,BIND_AUTO_CREATE))
            throw new IllegalStateException("Cannot bind isolated carrier");
    }
    protected void onDestroy() {
        if(connection!=null)unbindService(connection);
        if(isolatedConnection!=null)unbindService(isolatedConnection);
        super.onDestroy();
    }
}
