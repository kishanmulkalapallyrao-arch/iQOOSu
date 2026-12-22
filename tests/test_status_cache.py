"""Exercise the actual Java cache: time boundaries, lifecycle and concurrent reads."""
from pathlib import Path
import subprocess
r = Path(__file__).resolve().parents[1]
out = r / 'build/status-cache-tests'
out.mkdir(parents=True, exist_ok=True)
h = out / 'StatusCacheTest.java'
h.write_text(r'''package dev.iqoosu.manager;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
public class StatusCacheTest {
 static int checks;
 static void ok(boolean b) {checks++; if(!b)throw new AssertionError("check "+checks);}
 public static void main(String[] args) throws Exception {
  StatusCache c=new StatusCache();
  ok(c.delay(0)==0); ok(c.begin(0,false)); ok(!c.begin(1,true)); ok(c.delay(1)==-1);
  c.failed(1000);ok(c.delay(2999)==1);ok(!c.begin(2999,false));ok(c.begin(3000,false));
  Map<String,String> m=new HashMap<>();m.put("ROOT","1");m.put("DEVICE","test");
  c.complete(m,17000);m.put("ROOT","0");ok(c.delay(76999)==1);ok(c.delay(77000)==0);
  Map<String,String> copy=c.snapshot();copy.clear();ok(c.snapshot().size()==2);
  ok(!c.begin(18000,false));ok(c.begin(18000,true));c.failed(20000);
  ok(c.snapshot().get("DEVICE").equals("test"));ok(c.snapshot().get("ROOT").equals("0"));ok(c.delay(21999)==1);
  c.invalidate();ok(c.delay(20000)==0);
  AtomicInteger calls=new AtomicInteger();Runnable listener=calls::incrementAndGet;
  c.subscribe(listener);c.subscribe(listener);c.complete(m,40000);ok(calls.get()==1);
  c.unsubscribe(listener);c.failed(50000);ok(calls.get()==1);
  Runnable[] self=new Runnable[1];self[0]=()->c.unsubscribe(self[0]);c.subscribe(self[0]);
  c.subscribe(listener);c.failed(60000);ok(calls.get()==2);c.unsubscribe(listener);
  c.invalidate();AtomicInteger started=new AtomicInteger();CountDownLatch go=new CountDownLatch(1);
  Thread[] threads=new Thread[32];for(int i=0;i<threads.length;i++) {
   threads[i]=new Thread(()->{try{go.await();if(c.begin(70000,false))started.incrementAndGet();}catch(Exception e){throw new RuntimeException(e);}});threads[i].start();
  }
  go.countDown();for(Thread t:threads)t.join();ok(started.get()==1);
  c.failed(80000);ok(c.delay(109999)==1);ok(c.delay(110000)==0);
  m.put("ROOT","1");c.complete(m,96000);ok(c.delay(156000)==0);
  m.put("RECOVERING","1");c.complete(m,100000);ok(c.delay(101999)==1);ok(c.delay(102000)==0);
  m.put("RECOVERING","0");m.put("RESTART_ERROR","retry");c.complete(m,110000);ok(c.delay(124999)==1);ok(c.delay(125000)==0);
  ok(c.begin(125000,false));c.invalidate();c.complete(m,126000);ok(c.delay(126000)==0);
  ok(c.begin(126000,false));c.invalidate();c.failed(127000);ok(c.delay(127000)==0);
  m.put("RESTART_ERROR","");m.put("PENDING","1");c.complete(m,128000);ok(c.delay(143000)==0);
  c.failed(144000,true);ok(c.snapshot().get("ROOT").equals("1"));ok(c.snapshot().get("STATUS_STALE").equals("1"));ok(c.delay(146000)==0);
  c.complete(m,160000);ok(!c.snapshot().containsKey("STATUS_STALE"));
  c.failed(161000,false);ok(c.snapshot().get("ROOT").equals("0"));ok(c.snapshot().get("DEVICE").equals("test"));
  StatusCache retry=new StatusCache();long clock=0;long revision=retry.revision();
  for(long interval:new long[]{2000,5000,15000,30000,30000}){
   ok(retry.begin(clock,false));retry.failed(clock);ok(retry.revision()>revision);revision=retry.revision();
   ok(retry.delay(clock)==interval);ok(retry.delay(clock+interval-1)==1);clock+=interval;
  }
  retry.complete(Collections.singletonMap("ROOT","1"),clock);ok(retry.delay(clock)==60000);
  retry.failed(clock+1,true);ok(retry.delay(clock+1)==2000);
  retry.complete(Collections.singletonMap("ROOT","1"),clock+2);
  retry.complete(Collections.singletonMap("ROOT","0"),clock+3);ok(retry.delay(clock+3)==2000);
  System.out.println(checks+" cache assertions PASS (including 32 simultaneous callers)");
 }
}''', encoding='utf-8')
subprocess.run(['javac', '-d', str(out), str(r/'app/src/main/java/dev/iqoosu/manager/StatusCache.java'), str(h)], check=True)
subprocess.run(['java', '-cp', str(out), 'dev.iqoosu.manager.StatusCacheTest'], check=True)
