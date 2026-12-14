#!/bin/ksh
[[ ! -e "/mnt/app" ]] && mount -t qnx6 /dev/mnanda0t177.1 /mnt/app
mount -uw /mnt/app
rm -fv /mnt/app/eso/hmi/lsd/jars/SpoilerMemory.jar
rm -fv /mnt/ota/modkit/spoiler_memory.txt
ls -la /mnt/app/eso/hmi/lsd/jars
