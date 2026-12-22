import subprocess, pathlib, sys, shlex, os
ADB=[str(pathlib.Path.home()/'scoop/apps/android-clt/current/platform-tools/adb.exe')]
def adb(*args,timeout=45):
 return subprocess.run(ADB+list(args),capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=timeout)
def root(cmd,timeout=45):
 return adb('shell','sux','-c',shlex.quote(cmd),timeout=timeout)
if __name__=='__main__':
 sys.stdout.reconfigure(encoding='utf-8',errors='replace')
 sys.stderr.reconfigure(encoding='utf-8',errors='replace')
 result=root(sys.argv[1]);print(result.stdout);print(result.stderr,end='');sys.exit(result.returncode)
