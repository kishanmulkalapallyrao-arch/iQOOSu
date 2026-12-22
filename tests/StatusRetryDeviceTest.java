package dev.iqoosu.manager;

import dev.iqoosu.manager.bootstrap.RootService;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Read-only device checks: never launches the root payload or repairs policy. */
public final class StatusRetryDeviceTest {
    static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args) throws Exception {
        RootBackend backend=new RootBackend(new android.content.ContextWrapper(null){
            @Override public android.content.Context getApplicationContext(){return this;}
        },null);
        Method output=RootBackend.class.getDeclaredMethod("checkedOutput",String.class);output.setAccessible(true);
        require(output.invoke(backend,"uid=0\nIQOOSU_RESULT=0").toString().contains("uid=0"),"success lost");
        String[] failures={"IQOOSU_RESULT=5","out of memory (os error 12)\nIQOOSU_RESULT=5","partial output",null};
        for(int i=0;i<failures.length;i++){
            try{output.invoke(backend,failures[i]);throw new AssertionError("failure accepted");}
            catch(InvocationTargetException expected){String msg=expected.getCause().getMessage();
                require(i==0?msg.contains("exit 5")&&msg.contains("does not mean root access was lost"):i==1?msg.contains("allocate memory"):msg.contains("did not return a result"),msg);
            }
        }
        RootService service=new RootService();
        Field prepared=RootService.class.getDeclaredField("prepared");prepared.setAccessible(true);prepared.setBoolean(service,true);
        Method marker=RootService.class.getDeclaredMethod("marker");marker.setAccessible(true);
        require(((java.io.File)marker.invoke(service)).exists(),"This test needs the existing current-boot attempt marker");
        Method blocked=RootService.class.getDeclaredMethod("blockedReason");blocked.setAccessible(true);
        require(blocked.invoke(service).equals(""),"Old attempt marker still blocks retries");
        Field busy=RootService.class.getDeclaredField("busy");busy.setAccessible(true);((AtomicBoolean)busy.get(service)).set(true);
        require(service.startRoot().equals("Another operation is running."),"Concurrent attempt allowed");
        require(!service.logs().contains("Starting one root attempt"),"Unexpected payload launch");
        require(backend.verifyExistingRoot(),"Existing UID 0 unavailable");
        System.out.println("PASS: result 5, OOM, missing/null output, current-boot retry gate, concurrency guard, UID 0. No payload launched.");
        System.exit(0);
    }
}
