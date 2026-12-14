#!/bin/ksh
# SpoilerMemory.jar shadows one lsd.jar class, built from MH2p_ER_AUG35_P2711.
# On any other firmware the shadow class could break the HMI, so install only on that exact build.
JARS=/mnt/app/eso/hmi/lsd/jars
JAR=$JARS/SpoilerMemory.jar
if [[ "$OEM$TYPE" != "AUG35" || "$RELEASE_TYPE$SOFTWARE_VERSION" != "P2711" ]]; then
    echo "error: built for AUG35 P2711, this unit is $OEM$TYPE $RELEASE_TYPE$SOFTWARE_VERSION. Nothing installed."
    exit 0
fi
[[ ! -e "/mnt/app" ]] && mount -t qnx6 /dev/mnanda0t177.1 /mnt/app
mount -uw /mnt/app
if [[ ! -d $JARS ]]; then
    echo "error: $JARS does not exist"
    exit 0
fi
# The diagnostic SpoilerLog mod shadows the same class; two shadows on the bootclasspath conflict.
rm -fv $JARS/SpoilerLog.jar
cp -Vf "$MOD_PATH/SpoilerMemory.jar" "$JAR"
# cmp may not exist on the unit; only a real mismatch removes the jar.
if whence cmp > /dev/null && ! cmp -s "$MOD_PATH/SpoilerMemory.jar" "$JAR"; then
    rm -f "$JAR"
    echo "error: copy check failed, jar removed"
else
    echo "SpoilerMemory.jar installed"
fi
ls -la $JARS
