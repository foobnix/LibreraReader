#!/usr/bin/env bash

# The whole release, built on the MuPDF there is a link script for: ./all-release.sh 1.28.5
# (or through all-release-1.28.5.sh). The MuPDF version is written beside the builds.
MUPDF=${1:-1.28.5}
if [ ! -f "./link_to_mupdf_$MUPDF.sh" ]; then
  echo "Usage: $0 <mupdf version>, one of:" $(ls link_to_mupdf_*.sh | sed 's/link_to_mupdf_//; s/\.sh//')
  exit 1
fi

#git reset --hard
#git pull

./fonts.sh || exit 1

# A Gradle home of its own, so this build runs at the same time as the builds of other apps
# (LibreraX) without sharing their daemons, caches or locks: ./gradlew -stop at the end only
# stops the daemons of this home. The settings (signing keys, librera_* folders) stay in the
# global ~/.gradle/gradle.properties, linked into it. The first build downloads Gradle and the
# dependencies into it once.
export GRADLE_USER_HOME="$HOME/.gradle-librerareader"
mkdir -p "$GRADLE_USER_HOME" || exit 1
if [ ! -e "$GRADLE_USER_HOME/gradle.properties" ]; then
  ln -s "$HOME/.gradle/gradle.properties" "$GRADLE_USER_HOME/gradle.properties" || exit 1
fi
echo "Gradle home: $GRADLE_USER_HOME"

#/usr/libexec/java_home -V
if [ "$(uname)" == "Darwin" ]; then
  export JAVA_HOME=`/usr/libexec/java_home -v 24`
else
  # librera_java_home in the global ~/.gradle/gradle.properties, else the JDK of Android Studio
  LIBRERA_JAVA_HOME=$(sed -n 's/^librera_java_home=//p' "${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties" | tail -n 1)
  export JAVA_HOME="${LIBRERA_JAVA_HOME:-$HOME/.local/share/JetBrains/Toolbox/apps/android-studio/jbr}"
fi
####################################

./link_to_mupdf_$MUPDF.sh || exit 1

cd ../

# One gradle run at a time, and nothing is built until the raised version is on disk.
CODE_BEFORE=$(sed -n 's/^appCodeNumber=//p' app/gradle.properties | tr -d ' \r')

./gradlew --no-build-cache clean || exit 1
./gradlew --no-build-cache incVersion || exit 1
./gradlew --no-build-cache updateFDroid || exit 1

CODE_AFTER=$(sed -n 's/^appCodeNumber=//p' app/gradle.properties | tr -d ' \r')
if [ -z "$CODE_AFTER" ] || [ "$CODE_AFTER" = "$CODE_BEFORE" ]; then
  echo "ERROR: incVersion left appCodeNumber at $CODE_BEFORE"
  exit 1
fi
echo "Version raised: $CODE_BEFORE -> $CODE_AFTER"

#./gradlew assemblePdf_v2Release bundlePdf_v2Release
#./gradlew assembleEbookaRelease bundleEbookaRelease


./gradlew --no-build-cache assembleLibreraRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assemblePdf_v2Release -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleEbookaRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assemblePdf_classicRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleTts_readerRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleEpub_readerRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleProRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleTts_readerRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleEpub_readerRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleFdroidRelease -Pmupdf=$MUPDF || exit 1

./gradlew --no-build-cache assembleFdroidWRelease -Pmupdf=$MUPDF || exit 1
./gradlew --no-build-cache assembleProWRelease -Pmupdf=$MUPDF || exit 1


./gradlew --no-build-cache copyApks -Prelease -Pmupdf=$MUPDF || exit 1
# Crash reports on Play stay obfuscated for an app uploaded as APKs: Play gets the R8 mapping only
# inside an .aab. For each app uploaded as APKs, upload "<app>-mapping.txt" from the release folder
# in Play Console > App bundle explorer > the version > Downloads > ReTrace mapping file.
./gradlew -stop

# Native debug symbols for Play Console crash reports (App bundle explorer > Downloads > Assets):
# debug info of every unstripped library from ndk-build - libmupdf.so and the ones of
# Builder/jni/Librera-libs.mk, libarchive.so and liblame.so - one folder per ABI
VERSION_BASE=$(sed -n 's/^appVersionNumberBase=//p' app/gradle.properties)
VERSION_INDEX=$(sed -n 's/^appVersionNumberIndex=//p' app/gradle.properties)
if [ -z "$VERSION_BASE" ] || [ -z "$VERSION_INDEX" ]; then
  echo "ERROR: no version in app/gradle.properties"
  exit 1
fi
VERSION=$VERSION_BASE.$VERSION_INDEX
# The version's folder in librera_release_dir, where copyApks put the APKs, bundles and mappings.
# The symbols stay there: the Testing folders (librera_builds_dir, librera_beta_dir) only get the
# builds themselves.
RELEASE_DIR=$(sed -n 's/^librera_release_dir=//p' "${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties" | tail -n 1)
if [ -z "$RELEASE_DIR" ]; then
  echo "ERROR: librera_release_dir is not set in ~/.gradle/gradle.properties"
  exit 1
fi
RELEASE_DIRS=("$RELEASE_DIR/$VERSION")
# llvm-objcopy of the NDK: librera_ndk_dir in the global ~/.gradle/gradle.properties
NDK_DIR=$(sed -n 's/^librera_ndk_dir=//p' "${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties" | tail -n 1)
if [ -z "$NDK_DIR" ]; then
  echo "ERROR: librera_ndk_dir is not set in ~/.gradle/gradle.properties"
  exit 1
fi
if [ "$(uname)" == "Darwin" ]; then
  OBJCOPY="$NDK_DIR/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-objcopy"
else
  OBJCOPY="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objcopy"
fi
SYMBOLS=$(mktemp -d)
for ABI in armeabi-v7a arm64-v8a x86 x86_64; do
  mkdir -p "$SYMBOLS/$ABI"
  for LIB in Builder/mupdf-$MUPDF/platform/librera/obj/local/$ABI/*.so; do
    "$OBJCOPY" --only-keep-debug "$LIB" "$SYMBOLS/$ABI/$(basename "$LIB").dbg" || exit 1
  done
done
SYMBOLS_ZIP="Librera-$VERSION-mupdf$MUPDF-native-debug-symbols.zip"
for D in "${RELEASE_DIRS[@]}"; do
  mkdir -p "$D"
  rm -f "$D/$SYMBOLS_ZIP"
  (cd "$SYMBOLS" && zip -qr "$D/$SYMBOLS_ZIP" .) || exit 1
  echo "Symbols: $D/$SYMBOLS_ZIP"
done
rm -rf "$SYMBOLS"
# Native debug end

cd Builder
#./remove_all.sh
