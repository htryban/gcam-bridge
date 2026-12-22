[ "$ARCH" = arm64 ] || abort "! arm64 only"
# Selfie camera ids are specific to this phone.
if [ "$(getprop ro.product.device)" = blanc ]; then touch "$MODPATH/razr_front"; fi
