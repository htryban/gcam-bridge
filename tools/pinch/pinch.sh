#!/system/bin/sh
for v in $(tr '\0' '\n' < /proc/$(pidof system_server)/environ | grep -E '^(BOOTCLASSPATH|DEX2OATBOOTCLASSPATH|SYSTEMSERVERCLASSPATH|ANDROID_ROOT|ANDROID_DATA|ANDROID_ART_ROOT|ANDROID_I18N_ROOT|ANDROID_TZDATA_ROOT)='); do export "$v"; done
export CLASSPATH=/data/local/tmp/pinch.dex; exec app_process /system/bin Pinch "$@"
