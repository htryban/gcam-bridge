#!/bin/sh
# Builds the Zygisk module zip with Debian's clang (no NDK).
set -eu
cd "$(dirname "$0")"
J=$(dirname "$(readlink -f /usr/bin/javac)")/../include
F="--target=aarch64-linux-android34 -std=c++17 -Os -fPIC -ffreestanding -fno-exceptions -fno-rtti -fno-threadsafe-statics -fno-builtin -fno-stack-protector -fvisibility=hidden -nostdinc++ -Iinc -I$J -I$J/linux -Wall"
rm -rf out; mkdir -p out module/zygisk
SDK=/opt/android-sdk
javac -nowarn --release 17 -cp $SDK/android-36/android.jar -d out java/com/trydent/gcambridge/FoldLens.java 2>&1 | grep -v '^Note' || true
java -cp $SDK/android-16/lib/d8.jar com.android.tools.r8.D8 --release --min-api 34 --lib $SDK/android-36/android.jar --output out $(find out -name '*.class')
clang++ $F ${TEST:+-DTEST_ENTRY} -c src/main.cpp -o main.o
clang++ --target=aarch64-linux-android34 -shared -nostdlib -fuse-ld=lld -Wl,-z,max-page-size=16384,-z,defs,-z,relro,-z,now,--hash-style=both,-soname,libgcam_bridge.so,-s main.o -o "${TEST:-module/zygisk/arm64-v8a.so}"
[ -z "${TEST:-}" ] || exit 0
rm -f GCamBridge-zygisk.zip; (cd module && zip -qr ../GCamBridge-zygisk.zip .)
ls -l module/zygisk/arm64-v8a.so GCamBridge-zygisk.zip
