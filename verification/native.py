"""Link the 0.1.17 thumbnail bridge to a single checksum-pinned VLC 3 AAR with Zig 0.14.1."""
from pathlib import Path
from zipfile import ZipFile
from hashlib import sha256
import os, subprocess, sys, shutil

aar, jdk, out = [Path(p).resolve() for p in sys.argv[1:]]
pins = {name:digest for digest,name in (row.split() for row in
        Path(__file__).with_name('engines.sha256').read_text().splitlines())}
if sha256(aar.read_bytes()).hexdigest() != pins.get(aar.name):
    raise ValueError('Unexpected LibVLC artifact')
src = Path(__file__).resolve().parents[1] / 'app/src/main/c/preview.c'
out.mkdir(exist_ok=True, parents=True)
zig = shutil.which('zig')
if not zig:
    raise SystemExit('Install Zig 0.14.1 and put zig on PATH')
os.environ['ZIG_GLOBAL_CACHE_DIR']=str(out/'cache')
os.environ['ZIG_LOCAL_CACHE_DIR']=str(out/'local')
def call(*args):
    subprocess.run([zig,*map(str,args)],check=True,cwd=out)
# JDK JNI layout is shared. Use Android's integer types and calling convention.
(out/'jni_md.h').write_text('''#define JNIEXPORT __attribute__((visibility("default")))
#define JNIIMPORT
#define JNICALL
typedef int jint;
typedef long long jlong;
typedef signed char jbyte;
''')
(out/'stdio.h').write_text('')
(out/'stdarg.h').write_text('typedef __builtin_va_list va_list;')
shutil.copy(jdk/'include/jni.h',out/'jni.h')
targets={'arm64-v8a':'aarch64-linux-android','armeabi-v7a':'arm-linux-androideabi','x86':'i686-linux-android','x86_64':'x86_64-linux-android'}
with ZipFile(aar) as z:
    selected = aar.stem.removeprefix('libvlc-')
    expected = {f'jni/{selected}/{lib}.so' for lib in ('libvlc','libvlcjni','libc++_shared')}
    if selected not in targets or {n for n in z.namelist() if n.endswith('.so')} != expected:
        raise ValueError('Unexpected native library set')
    for abi,target in targets.items():
        if abi != selected:
            continue
        path=out/abi
        path.mkdir(exist_ok=True)
        vlc=path/'libvlc.so'
        vlc.write_bytes(z.read('jni/'+abi+'/libvlc.so'))
        extras=['-march=armv7-a','-mfloat-abi=softfp'] if abi=='armeabi-v7a' else []
        obj=path/'preview.o'
        call('clang','-target',target,*extras,'-std=c11','-ffreestanding','-nostdinc','-I.', '-O2',
             '-fPIC','-fno-stack-protector','-fvisibility=hidden','-c',src,'-o',obj)
        dest=out/'libs'/abi/'libnyxpreview.so'
        dest.parent.mkdir(exist_ok=True,parents=True)
        call('ld.lld','-shared','-soname','libnyxpreview.so','-z','max-page-size=16384',
             '-z','relro','-z','now','--strip-all',obj,vlc,'-o',dest)
        print(abi,dest.stat().st_size,'bytes',flush=True)
