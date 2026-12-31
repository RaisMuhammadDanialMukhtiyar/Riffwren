"""Check a clean package.py build using the JDK dependency analyzer. No code in the inspected JARs runs."""
import argparse, hashlib, os, subprocess, sys
from pathlib import Path
def digest(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
def check(project,tools,build,extra):
    inputs=[build/'ids.jar',build/'zoop.jar']
    for row in (project/'verification/runtime.sha256').read_text().splitlines():
        h,n=row.split()
        path=project/'dependencies/runtime'/n
        if digest(path)!=h: raise ValueError('Unexpected '+n)
        inputs.append(path if path.suffix=='.jar' else build/(path.stem+'.jar'))
    vlc,=build.glob('libvlc-*.jar')
    inputs.append(vlc)
    sdk=tools/'sdk/platforms/android-36/android.jar'
    cp=[sdk,*inputs]
    if extra:
        for row in (project/'verification/analysis.sha256').read_text().splitlines():
            h,n=row.split()
            jar=project/'dependencies/analysis'/n
            if digest(jar)!=h: raise ValueError('Unexpected '+n)
            cp.append(jar)
    for f in cp:
        if not f.is_file(): raise FileNotFoundError(f)
    jdeps=tools/'jdk/bin'/('jdeps.exe' if os.name=='nt' else 'jdeps')
    # Android consumes base classes, not the Java 9+ module descriptors in META-INF/versions.
    res=subprocess.run([jdeps,'--multi-release','base','--missing-deps','--class-path',os.pathsep.join(map(str,cp)),*inputs],capture_output=True,text=True)
    lines=[s for s in res.stdout.splitlines() if 'not found' in s and '->' in s and not s.rstrip().endswith('-> not found')]
    missing=sorted({s.split('->')[-1].split()[0] for s in lines})
    # Android's android.jar contains its own platform stubs for JDK package names.
    other=[s for s in res.stdout.splitlines() if not (
        s.startswith('Warning: split package: ') and 'jrt:/' in s and s.endswith(str(sdk)))]
    print('JDK jdeps checked',len(inputs),'inputs,',len(cp)-len(inputs)-1,'analysis-only JARs, unresolved types',len(missing))
    if missing: print(*missing,sep='\n')
    if res.returncode or res.stderr.strip() or other:
        print(res.stderr,'\n'.join(other[:10]))
        sys.exit(1)
if __name__=='__main__':
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('tools',type=Path)
    cli.add_argument('build',type=Path)
    cli.add_argument('--without-annotations',action='store_true')
    args=cli.parse_args()
    check(Path(__file__).resolve().parents[1],args.tools.resolve(),args.build.resolve(),not args.without_annotations)
