#!/bin/sh
# Desktop tests for Wake by CJVFX pure logic (Geo + TripLogic).
set -e
cd "$(dirname "$0")/.."
JDK="$HOME/workspace/toolchain/jdk17/bin"
mkdir -p desktop-test/classes
"$JDK/javac" -encoding UTF-8 -d desktop-test/classes \
    app/src/main/java/com/cjd/ziijhaywake/Geo.java \
    app/src/main/java/com/cjd/ziijhaywake/TripLogic.java \
    app/src/main/java/com/cjd/ziijhaywake/RouteLogic.java \
    app/src/main/java/com/cjd/ziijhaywake/NavLogic.java \
    app/src/main/java/com/cjd/ziijhaywake/OfflineTiles.java \
    app/src/main/java/com/cjd/ziijhaywake/Regions.java \
    app/src/main/java/com/cjd/ziijhaywake/MiniJson.java \
    app/src/main/java/com/cjd/ziijhaywake/WeatherLogic.java \
    app/src/main/java/com/cjd/ziijhaywake/GuideLogic.java \
    app/src/main/java/com/cjd/ziijhaywake/Friendly.java \
    app/src/main/java/com/cjd/ziijhaywake/BackLogic.java \
    desktop-test/TestWake.java
"$JDK/java" -cp desktop-test/classes TestWake
