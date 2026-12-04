"""Build and check the ARMv7/API17 AEC, and exercise the same C implementation on this host."""

from argparse import ArgumentParser
from pathlib import Path
import re
import subprocess


ROOT = Path(__file__).resolve().parent
SPEEX = ROOT / 'speexdsp'
SUPPORT = [ROOT / 'call_echo.c', *(SPEEX / f'{name}.c'
           for name in ('fftwrap', 'kiss_fft', 'kiss_fftr'))]
FLAGS = ['-std=c11', '-O2', '-fwrapv', '-fvisibility=hidden', '-ffunction-sections',
         '-fdata-sections', '-DFIXED_POINT', '-DUSE_KISS_FFT', '-DEXPORT=',
         '-I', SPEEX, '-I', SPEEX / 'include']
JNI_NAMES = {f'Java_local_headunit_diplay_NativeCallEcho_{name}'
             for name in ('create', 'process', 'reset', 'destroy')}


def run(*argv):
    return subprocess.check_output([str(arg) for arg in argv], text=True, stderr=subprocess.STDOUT)


def build_arm(ndk, out, mdf):
    tools = ndk / 'toolchains/llvm/prebuilt/windows-x86_64/bin'
    library = out / 'libdiplay_call_echo.so'
    run(tools / 'clang.exe', '--target=armv7a-linux-androideabi17', *FLAGS, '-shared',
        '-Wl,--no-undefined,--gc-sections,-z,relro,-z,now,-soname,libdiplay_call_echo.so',
        mdf, *SUPPORT, ROOT / 'call_echo_jni.c', '-lm', '-o', library)
    header = run(tools / 'llvm-readelf.exe', '-h', '-n', '-d', library)
    exported = run(tools / 'llvm-nm.exe', '-D', '--defined-only', '--format=posix', library)
    symbols = {line.split()[0] for line in exported.splitlines() if line.strip()}
    if ('ELF32' not in header or not re.search(r'Machine:\s+ARM\b', header)
            or 'Shared library: [libc.so]' not in header
            or not re.search(r'description data: 11 00 00 00\b', header)
            or symbols != JNI_NAMES):
        raise RuntimeError('Unexpected ARMv7/API17 ELF or JNI interface\n' + header + exported)
    (out / 'android-elf.txt').write_text(header + '\n' + exported, encoding='utf-8')
    print(library, flush=True)


def test_host(zig, out, mdf, expect_uncolored_capture):
    fixture = out / 'echo_fixture.exe'
    expectations = ('-DEXPECT_UNCOLORED_CAPTURE',) if expect_uncolored_capture else ()
    run(zig, 'cc', *FLAGS, *expectations, mdf, *SUPPORT, ROOT / 'echo_fixture.c', '-lm', '-o', fixture)
    result = subprocess.run([fixture], capture_output=True, text=True)
    report = result.stdout + result.stderr
    (out / 'host-fixture.txt').write_text(report, encoding='utf-8')
    print(report, end='', flush=True)
    if result.returncode:
        raise RuntimeError(f'Host AEC fixture exited {result.returncode}')


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument('--ndk', type=Path)
    parser.add_argument('--zig', type=Path)
    parser.add_argument('--output', type=Path, default=ROOT / 'dist')
    parser.add_argument('--mdf', type=Path, default=SPEEX / 'mdf.c')
    parser.add_argument('--expect-uncolored-capture', action='store_true')
    parser.add_argument('--target', default='both', choices=('arm', 'host', 'both'))
    args = parser.parse_args()
    if args.target in ('arm', 'both') and args.ndk is None:
        parser.error('--ndk must point to an installed Android NDK on Windows')
    if args.target in ('host', 'both') and args.zig is None:
        parser.error('--zig must point to Zig on Windows')
    out = args.output.resolve()
    out.mkdir(exist_ok=True, parents=True)
    try:
        if args.target in ('arm', 'both'):
            build_arm(args.ndk, out, args.mdf.resolve())
        if args.target in ('host', 'both'):
            test_host(args.zig, out, args.mdf.resolve(), args.expect_uncolored_capture)
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.output) from error


if __name__ == '__main__':
    main()
