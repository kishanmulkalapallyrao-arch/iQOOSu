package dev.iqoosu.probe;

public final class MountCarrier extends android.app.Service {
    public android.os.IBinder onBind(android.content.Intent intent) {
        return new android.os.Binder() {
            protected boolean onTransact(int code,android.os.Parcel data,android.os.Parcel reply,int flags) {
                if(code!=1)return false;
                reply.writeString(MountPreload.snapshot);
                reply.writeString(MountSnapshot.capture());
                return true;
            }
        };
    }
}
