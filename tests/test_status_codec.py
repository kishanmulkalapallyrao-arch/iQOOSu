"""Regression tests: /proc parsing and module hex signatures, using actual Java code."""
from pathlib import Path
import subprocess
r=Path(__file__).resolve().parents[1]
out=r/'build/status-tests';out.mkdir(parents=True,exist_ok=True)
h=out/'StatusCodecTest.java'
h.write_text(r'''package dev.iqoosu.manager;
import java.util.Arrays;
public class StatusCodecTest {
 public static void main(String[] args) {
  for(String valid:new String[]{"IQOOSU_RESULT=0", "uid=0\r\nIQOOSU_RESULT=0\r\n\n", "IQOOSU_RESULT=1\nIQOOSU_RESULT=0\n"})if(!StatusCodec.rootCommandSucceeded(valid))throw new AssertionError(valid);
  for(String invalid:new String[]{"", "IQOOSU_RESULT=01", "prefixIQOOSU_RESULT=0", "IQOOSU_RESULT=0\nIQOOSU_RESULT=1\n", "IQOOSU_RESULT=0\ntruncated", "IQOOSU_RESULT=0suffix"})if(StatusCodec.rootCommandSucceeded(invalid))throw new AssertionError(invalid);
  if(StatusCodec.rootCommandSucceeded(null))throw new AssertionError("null output");
  for(int code:new int[]{0,1,5,12,127,255})if(!Integer.valueOf(code).equals(StatusCodec.rootCommandExitCode("operation output\nIQOOSU_RESULT="+code+"\n")))throw new AssertionError("exit "+code);
  for(String invalid:new String[]{"IQOOSU_RESULT=256","IQOOSU_RESULT=-1","IQOOSU_RESULT=05","IQOOSU_RESULT=5\npartial","prefixIQOOSU_RESULT=5","IQOOSU_RESULT=99999"})if(StatusCodec.rootCommandExitCode(invalid)!=null)throw new AssertionError(invalid);
  if(StatusCodec.rootCommandExitCode(null)!=null)throw new AssertionError("null exit");
  for(String value:new String[]{"0","1","2"}) {
   if(!StatusCodec.seccompValue("Name:\ttest\r\nSeccomp_filters:\t3\r\nSeccomp:\t"+value+"\r\n").equals(value))throw new AssertionError("proc parsing");
   if(StatusCodec.seccompLabel(" "+value+"\r").equals("Unavailable"))throw new AssertionError("label whitespace");
  }
  for(String body:new String[]{"Seccomp_filters: 0", "Seccomp: ", "Seccomp: x", "Seccomp: 20"})if(!StatusCodec.seccompValue(body).equals("Unknown"))throw new AssertionError(body);
  if(!Arrays.equals(StatusCodec.hexSignature("00fF10aB"),new byte[]{0,-1,16,-85}))throw new AssertionError("hex");
  for(String malformed:new String[]{"","a","z0","===="}) {boolean rejected=false;try{StatusCodec.hexSignature(malformed);}catch(IllegalArgumentException e){rejected=true;}if(!rejected)throw new AssertionError(malformed);}
  System.out.println("Seccomp modes, CRLF, missing/invalid values and signature hex decoding PASS");
 }
}
''',encoding='utf-8')
subprocess.run(['javac','-encoding','UTF-8','-d',str(out),str(r/'app/src/main/java/dev/iqoosu/manager/StatusCodec.java'),str(h)],check=True)
subprocess.run(['java','-cp',str(out),'dev.iqoosu.manager.StatusCodecTest'],check=True)
