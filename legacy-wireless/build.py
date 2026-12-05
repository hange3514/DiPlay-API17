from pathlib import Path
import os, re, subprocess, sys, zipfile, shutil

ROOT=Path(__file__).resolve().parent
TC=Path(os.environ.get('DIPLAY_TOOLCHAIN', ROOT.parents[1]/'toolchain')).expanduser().resolve()
JAVA=next((TC/'jdk21').glob('*/bin/java.exe'))
BUILD=ROOT/'build'; BUILD.mkdir(exist_ok=True)
def run(cmd, name):
    native=name in ('aapt','align','stable-aapt','stable-align')
    argv=[]
    for value in cmd:
        if native and isinstance(value, Path) and value.drive == ROOT.drive:
            argv.append(os.path.relpath(value, ROOT))
        else:
            argv.append(str(value))
    argv[0]=str(cmd[0])
    p=subprocess.run(argv,capture_output=True,cwd=ROOT if native else None)
    (BUILD/(name+'.log')).write_bytes(p.stdout+p.stderr)
    print(name, p.returncode, flush=True)
    if p.returncode:
        print((p.stdout+p.stderr).decode('utf-8','replace')[:10000].encode('ascii','backslashreplace').decode())
        raise SystemExit(p.returncode)
def compile_kotlin(files, output, extra=(), platform='android17.jar'):
    cp=os.pathsep.join((TC/n).as_posix() for n in [platform,'kotlin-stdlib.jar','annotations.jar','bcprov.jar','bctls.jar','bcutil.jar','junit.jar','hamcrest.jar'])
    args=['-no-stdlib','-no-reflect','-jvm-target','1.8','-Xlambdas=class','-classpath',cp,'-d',output.as_posix(),*extra,*[p.as_posix() for p in files]]
    argfile=BUILD/'kotlin.args';argfile.write_text('\n'.join('"'+s.replace('\\','/')+'"' for s in args),'utf-8')
    run([JAVA,'-Dfile.encoding=UTF-8','-Xmx2g','-cp',TC/'*','org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','@'+str(argfile)],'compile')
if __name__=='__main__':
    native=BUILD/'libdiplayusb.so'
    if '--package-only' not in sys.argv:
        # This branch's NativeIpStack JNI bindings and lwIP sources are required at runtime.
        # Never silently substitute the older 0.53.31 native library, which lacks them.
        # JNI's C declarations use no stdio types. Keep its complete ABI/header and copyright,
        # omitting that unused include for this sysroot-free build.
        jni=(JAVA.parents[1]/'include/jni.h').read_text(encoding='utf-8')
        (BUILD/'jni.h').write_text(jni.replace('#include <stdio.h>', '/* Unused stdio include omitted by legacy/build.py. */'),encoding='utf-8')
        lwip=ROOT/'native/lwip'
        lwip_sources=sorted((lwip/'src/core').rglob('*.c'))+sorted((lwip/'src/api').glob('*.c'))+[lwip/'src/netif/ethernet.c',ROOT/'native/userland/sys_arch_android_api17.c']
        run([TC/'zig/ziglang/zig.exe','cc','-target','arm-linux-android','-D__ANDROID_API__=17','-U__ANDROID__','-mcpu=cortex_a9','-mfloat-abi=softfp','-O2','-fno-vectorize','-fno-slp-vectorize','-fPIC','-fvisibility=hidden','-ffunction-sections','-fdata-sections','-Wl,--gc-sections','-Wl,--no-undefined','-fno-stack-protector','-fno-unwind-tables','-fno-asynchronous-unwind-tables','-nostdlib','-shared','-pthread','-I',ROOT/'native','-I',BUILD,'-I',ROOT/'native/userland','-I',lwip/'src/include','-I',lwip/'contrib/ports/unix/port/include','-idirafter',TC/'zig/ziglang/lib/libc/include/generic-musl','-idirafter',TC/'zig/ziglang/lib/libc/include/arm-linux-musl','-idirafter',TC/'zig/ziglang/lib/libc/include/any-linux-any','-Wl,--hash-style=sysv','-Wl,-soname,libdiplayusb.so',ROOT/'native/usb.c',ROOT/'native/startup_usb.c',ROOT/'native/crypto.c',ROOT/'native/monocypher/monocypher.c',ROOT/'native/alsa_probe.c',*lwip_sources,ROOT/'native/userland/lwip_jni.c',TC/'libc-api17-arm.so','-o',native],'native')
    if not native.is_file():
        raise SystemExit('Refusing to package without the native library')
    mic_opus = BUILD / 'libdiplay_mic_opus.so'
    if '--package-only' not in sys.argv or not mic_opus.is_file():
        run([sys.executable, ROOT / 'build_native_uplink_opus.py'], 'native-mic-opus')
    mic_opus_bytes = mic_opus.read_bytes()
    if not mic_opus_bytes.startswith(b'\x7fELF\x01\x01') or mic_opus_bytes[18:20] != b'\x28\x00':
        raise SystemExit('Native Opus library must be ARM ELF32')
    for method in ('nativeCreate', 'nativeEncode', 'nativeSetComplexity', 'nativeDestroy',
                   'nativeCreateDecoder', 'nativeDecode', 'nativeResetDecoder', 'nativeDestroyDecoder'):
        name = ('Java_local_headunit_diplay_NativeUplinkOpus_' + method).encode('ascii')
        if name + b'\x00' not in mic_opus_bytes:
            raise SystemExit('Missing native Opus export: ' + method)
    echo_native = Path(os.environ['DIPLAY_CALL_ECHO_NATIVE']).expanduser().resolve(strict=True)
    echo_bytes = echo_native.read_bytes()
    if not echo_bytes.startswith(b'\x7fELF\x01\x01') or echo_bytes[18:20] != b'\x28\x00':
        raise SystemExit('The call echo processor must be ARM ELF32')
    for method in ('create', 'process', 'reset', 'destroy'):
        symbol = ('Java_local_headunit_diplay_NativeCallEcho_' + method).encode('ascii')
        if symbol + b'\x00' not in echo_bytes:
            raise SystemExit('Missing call echo JNI export: ' + method)
    native_bytes=native.read_bytes()
    for marker in (b"btstack_run_loop", b"libusb_submit_transfer", b"Java_local_headunit_diplay_UsbBtHostStack_native"):
        if marker in native_bytes:
            raise SystemExit(f"Refusing to package a previous USB Bluetooth implementation ({marker!r})")
    required_native_symbols=(
        b'Java_local_headunit_diplay_NativeIpStack_create',
    )
    missing=[symbol.decode('ascii') for symbol in required_native_symbols if symbol not in native_bytes]
    if missing:
        raise SystemExit('Refusing to package native library missing JNI entry point(s): '+', '.join(missing))
    compile_kotlin(sorted((ROOT/'src').rglob('*.kt'))+sorted((ROOT/'src').rglob('*.java')),BUILD/'core.jar')
    classes=BUILD/'java'
    assert classes.resolve()==(ROOT/'build/java').resolve()
    if classes.exists():shutil.rmtree(classes)
    classes.mkdir()
    cp=os.pathsep.join(str(x) for x in [BUILD/'core.jar',TC/'android17.jar',TC/'kotlin-stdlib.jar',TC/'bcprov.jar'])
    run([JAVA.with_name('javac.exe'),'-encoding','UTF-8','-source','8','-target','8','-bootclasspath',TC/'android17.jar','-classpath',cp,'-d',classes,*sorted((ROOT/'src').rglob('*.java'))],'javac')
    with zipfile.ZipFile(BUILD/'java.jar','w') as z:
        for f in classes.rglob('*.class'):z.write(f,f.relative_to(classes).as_posix())
    dex=BUILD/'dex'
    if dex.exists():shutil.rmtree(dex)
    dex.mkdir()
    run([JAVA,'-Xmx3g','-cp',TC/'r8.jar','com.android.tools.r8.R8','--release','--min-api','17','--lib',TC/'android17.jar','--pg-conf',ROOT/'proguard.pro','--output',dex,'--pg-map-output',BUILD/'mapping.txt',BUILD/'core.jar',BUILD/'java.jar',TC/'kotlin-stdlib.jar',TC/'annotations.jar',TC/'bcprov.jar',TC/'bctls.jar',TC/'bcutil.jar'],'r8')
    bt=Path(os.environ['DIPLAY_BUILD_TOOLS']).expanduser().resolve(strict=True)
    android_jar=Path(os.environ['DIPLAY_RESOURCE_ANDROID_JAR']).expanduser().resolve(strict=True)
    res=BUILD/'res';res.mkdir(exist_ok=True)
    run([bt/'aapt.exe','package','-f','-M',ROOT/'AndroidManifest.xml','-S',res,'-S',ROOT/'res','-A',ROOT/'assets','-I',android_jar,'-F',BUILD/'unsigned.apk'],'aapt')
    with zipfile.ZipFile(BUILD/'unsigned.apk','a',compression=zipfile.ZIP_DEFLATED) as z:
        for f in (BUILD/'dex').glob('*.dex'):z.write(f,f.name)
        z.write(BUILD/'libdiplayusb.so','lib/armeabi-v7a/libdiplayusb.so')
        z.write(mic_opus, 'lib/armeabi-v7a/' + mic_opus.name)
        z.write(echo_native, 'lib/armeabi-v7a/libdiplay_call_echo.so')
    run([bt/'zipalign.exe','-f','4',BUILD/'unsigned.apk',BUILD/'aligned.apk'],'align')
    dist=ROOT/'dist';dist.mkdir(exist_ok=True)
    manifest=(ROOT/'AndroidManifest.xml').read_text(encoding='utf-8')
    match=re.search(r'android:versionName=["\']([^"\']+)["\']',manifest)
    if not match: raise SystemExit('AndroidManifest.xml has no versionName')
    safe_version=re.sub(r'[^A-Za-z0-9._-]+','_',match.group(1))
    apk=dist/('DiPlay_API17_'+safe_version+'.apk')
    signing_key = Path(os.environ['DIPLAY_SIGNING_KEYSTORE']).expanduser().resolve(strict=True)
    signing_alias = os.environ['DIPLAY_SIGNING_ALIAS']
    run([JAVA, '-jar', bt/'lib/apksigner.jar', 'sign', '--ks', signing_key,
         '--ks-key-alias', signing_alias, '--ks-pass', 'env:DIPLAY_SIGNING_STORE_PASSWORD',
         '--key-pass', 'env:DIPLAY_SIGNING_KEY_PASSWORD', '--min-sdk-version', '17',
         '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true',
         '--v3-signing-enabled', 'false', '--v4-signing-enabled', 'false',
         '--out', apk, BUILD/'aligned.apk'], 'sign')
    run([JAVA,'-jar',bt/'lib/apksigner.jar','verify','--min-sdk-version','17','--max-sdk-version','17','--verbose',apk],'verify')
    print('APK bytes',apk.stat().st_size)
