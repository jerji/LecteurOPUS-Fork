#!/bin/bash

name=${1}.xml
adb shell "su -c cat /data/data/ang3l.opus.decoder/files/card.xml" > cards/$name
adb shell "su -c cat /data/data/ang3l.opus.decoder/files/expected.xml" > expected/$name
