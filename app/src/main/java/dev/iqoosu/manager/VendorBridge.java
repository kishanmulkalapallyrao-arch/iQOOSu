package dev.iqoosu.manager;

import android.content.*;
import android.os.*;
import org.json.JSONObject;
import java.io.IOException;
import java.util.concurrent.*;

final class VendorBridge {
    static final class UnavailableException extends IOException {
        UnavailableException(String mode){super(mode.equals("halo")?"Use Set up & open, then choose Restart Android framework in IQOOSu Settings to load Halo. This keeps temporary root active. Return here after unlocking.":"Open "+(mode.equals("game")?"Game Space":"Origin Player settings")+", then return here. IQOOSu will check the connection automatically. If it still cannot connect, use Set up & open.");}
    }
    static String packageName(String mode){
        if(mode.equals("halo"))return "com.android.settings";
        if(!mode.equals("game")&&!mode.equals("player")&&!mode.equals("island"))throw new IllegalArgumentException("Unknown OriginOS integration");
        return mode.equals("game")?"com.vivo.gamecube":"com.vivo.musicwidgetmix";
    }
    static Intent settingsIntent(String mode){
        return new Intent().setClassName(packageName(mode),mode.equals("game")?"com.vivo.gamecube.GameCubeMainActivity":"com.vivo.musicwidgetmix.activity.WidgetMixSettingsActivity");
    }
    static JSONObject request(Context context,String mode,String operation,String pkg)throws Exception{
        if(mode.equals("halo")){
            // Prove both ends before any mutation: an audio-only connection would
            // otherwise let Settings silently discard an invisible custom row.
            JSONObject nativeList=requestTarget(context,mode,"status","","com.android.settings");
            JSONObject runtime=requestTarget(context,mode,operation,pkg,"android");
            if(!nativeList.optBoolean("native_list")||runtime.optInt("adapter")<3)throw new UnavailableException(mode);
            return runtime;
        }
        return requestTarget(context,mode,operation,pkg,packageName(mode));
    }
    private static JSONObject requestTarget(Context context,String mode,String operation,String pkg,String target)throws Exception{
        if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Vendor request on UI thread");
        Intent intent=new Intent("dev.iqoosu.manager.VENDOR_CONTROL").setPackage(target)
            .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES|Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra("mode",mode).putExtra("operation",operation).putExtra("package",pkg);
        CountDownLatch done=new CountDownLatch(1);String[] response={null};
        context.sendOrderedBroadcast(intent,null,new BroadcastReceiver(){
            @Override public void onReceive(Context c,Intent i){response[0]=getResultData();done.countDown();}
        },new Handler(Looper.getMainLooper()),0,null,null);
        if(!done.await(12,TimeUnit.SECONDS)||response[0]==null)throw new UnavailableException(mode);
        JSONObject result=new JSONObject(response[0]);
        if(!result.optBoolean("ok"))throw new IOException(result.optString("error","Vendor operation failed"));
        if(result.optInt("adapter",0)<2)throw new UnavailableException(mode);
        return result;
    }
}
