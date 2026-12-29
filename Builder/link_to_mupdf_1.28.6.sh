#!/usr/bin/env bash
#. ~/.profile

# get the location of this script, we will checkout mupdf into the same directory
BUILD_DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

cd $BUILD_DIR

VERSION_TAG="1.28.6"
MUPDF_FOLDER=mupdf-$VERSION_TAG

if [ "$1" == "fdroid" ]; then
  MUPDF_FOLDER=$MUPDF_FOLDER-fdroid
fi

git clone --recursive https://github.com/ArtifexSoftware/mupdf.git --branch $VERSION_TAG $MUPDF_FOLDER

MUPDF_ROOT=$BUILD_DIR/$MUPDF_FOLDER


MUPDF_JAVA=$MUPDF_ROOT/platform/librera
mkdir -p $MUPDF_JAVA/jni

SRC=jni/~mupdf-$VERSION_TAG
DEST=$MUPDF_ROOT/source
LIBS=$BUILD_DIR/../app/src/main/jniLibs

echo "MUPDF :" $VERSION_TAG
echo "================== "

mkdir $SRC
mkdir $MUPDF_FOLDER

cd $MUPDF_FOLDER

echo "=================="

if [ "$1" == "clean" ]; then
  git reset --hard &&  git clean -f -d
  rm -rf generated
  rm -rf build
  make clean
fi

if [ ! -d "build/release" ]; then
  make generate
  make release
fi

cd ..

rm -rf  $MUPDF_JAVA/jni
cp -Rp jni $MUPDF_JAVA/jni
mv $MUPDF_JAVA/jni/Android-$VERSION_TAG.mk $MUPDF_JAVA/jni/Android.mk


rm -r $LIBS
mkdir $LIBS

ln -s $MUPDF_JAVA/libs/armeabi-v7a $LIBS
ln -s $MUPDF_JAVA/libs/arm64-v8a $LIBS
ln -s $MUPDF_JAVA/libs/x86 $LIBS
ln -s $MUPDF_JAVA/libs/x86_64 $LIBS

# The second target, the flavours without MuPDF (the JS ones): the same libraries but libmupdf.so,
# in libs-nomupdf, which is filled from libs once the build below is done
LIBS_NOMUPDF=$BUILD_DIR/../app/src/noMupdf/jniLibs
rm -rf $LIBS_NOMUPDF
mkdir -p $LIBS_NOMUPDF
for ABI in armeabi-v7a arm64-v8a x86 x86_64; do
  ln -s $MUPDF_JAVA/libs-nomupdf/$ABI $LIBS_NOMUPDF
done

if [ "$1" == "copy" ]; then

cp -rpv $DEST/html/css-apply.c    $SRC/css-apply.c
cp -rpv $DEST/html/epub-doc.c     $SRC/epub-doc.c
cp -rpv $DEST/html/html-layout.c  $SRC/html-layout.c
cp -rpv $DEST/html/html-parse.c   $SRC/html-parse.c
cp -rpv $DEST/html/html-font.c    $SRC/html-font.c
cp -rpv $DEST/html/css-parse.c    $SRC/css-parse.c
cp -rpv $DEST/html/html-imp.h     $SRC/html-imp.h

cp -rpv $DEST/cbz/mucbz.c         $SRC/mucbz.c
cp -rpv $DEST/cbz/muimg.c         $SRC/muimg.c

cp -rpv $DEST/fitz/load-webp.c    $SRC/load-webp.c
cp -rpv $DEST/fitz/image.c        $SRC/image.c
cp -rpv $DEST/fitz/unzip.c        $SRC/unzip.c
cp -rpv $DEST/fitz/directory.c    $SRC/directory.c
cp -rpv $DEST/fitz/xml.c          $SRC/xml.c
cp -rpv $DEST/fitz/list-device.c  $SRC/list-device.c
cp -rpv $DEST/fitz/stext-search.c $SRC/stext-search.c
cp -rpv $DEST/fitz/draw-mesh.c    $SRC/draw-mesh.c
cp -rpv $DEST/fitz/bidi.c         $SRC/bidi.c
cp -rpv $DEST/fitz/font.c         $SRC/font.c
cp -rpv $DEST/pdf/pdf-xref.c      $SRC/pdf-xref.c

cp -rpv $DEST/fitz/image-imp.h                              $SRC/image-imp.h
cp -rpv $MUPDF_ROOT/include/mupdf/fitz/compressed-buffer.h  $SRC/compressed-buffer.h
cp -rpv $MUPDF_ROOT/include/mupdf/fitz/context.h            $SRC/context.h
cp -rpv $MUPDF_ROOT/include/mupdf/fitz/font.h               $SRC/font.h

cp -rpv $MUPDF_ROOT/thirdparty/openjpeg/src/lib/openjp2/j2k.c $SRC/j2k.c
cp -rpv $MUPDF_ROOT/thirdparty/openjpeg/src/lib/openjp2/pi.c  $SRC/pi.c

else

cp -rpv $SRC/css-apply.c         $DEST/html/css-apply.c
cp -rpv $SRC/epub-doc.c          $DEST/html/epub-doc.c
cp -rpv $SRC/html-layout.c       $DEST/html/html-layout.c
cp -rpv $SRC/html-parse.c        $DEST/html/html-parse.c
cp -rpv $SRC/html-font.c         $DEST/html/html-font.c
cp -rpv $SRC/css-parse.c         $DEST/html/css-parse.c
cp -rpv $SRC/html-imp.h          $DEST/html/html-imp.h

cp -rpv $SRC/mucbz.c             $DEST/cbz/mucbz.c
cp -rpv $SRC/muimg.c             $DEST/cbz/muimg.c

cp -rpv $SRC/load-webp.c         $DEST/fitz/load-webp.c
cp -rpv $SRC/image.c             $DEST/fitz/image.c
cp -rpv $SRC/unzip.c             $DEST/fitz/unzip.c
cp -rpv $SRC/directory.c         $DEST/fitz/directory.c
cp -rpv $SRC/xml.c               $DEST/fitz/xml.c
cp -rpv $SRC/list-device.c       $DEST/fitz/list-device.c
cp -rpv $SRC/stext-search.c      $DEST/fitz/stext-search.c
cp -rpv $SRC/draw-mesh.c         $DEST/fitz/draw-mesh.c
cp -rpv $SRC/bidi.c              $DEST/fitz/bidi.c
cp -rpv $SRC/font.c              $DEST/fitz/font.c
cp -rpv $SRC/pdf-xref.c          $DEST/pdf/pdf-xref.c

cp -rpv $SRC/image-imp.h         $DEST/fitz/image-imp.h
cp -rpv $SRC/compressed-buffer.h $MUPDF_ROOT/include/mupdf/fitz/compressed-buffer.h
cp -rpv $SRC/context.h $MUPDF_ROOT/include/mupdf/fitz/context.h
cp -rpv $SRC/font.h    $MUPDF_ROOT/include/mupdf/fitz/font.h

cp -rpv $SRC/j2k.c $MUPDF_ROOT/thirdparty/openjpeg/src/lib/openjp2/j2k.c
cp -rpv $SRC/pi.c $MUPDF_ROOT/thirdparty/openjpeg/src/lib/openjp2/pi.c

cd $MUPDF_JAVA

# The NDK: librera_ndk_dir in the global ~/.gradle/gradle.properties, and librera_fdroid_ndk_dir
# for the F-Droid build where it needs another one (the same NDK when it is not set)
GRADLE_PROPERTIES="${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties"
NDK_DIR=$(sed -n 's/^librera_ndk_dir=//p' "$GRADLE_PROPERTIES" | tail -n 1)
FDROID_NDK_DIR=$(sed -n 's/^librera_fdroid_ndk_dir=//p' "$GRADLE_PROPERTIES" | tail -n 1)
FDROID_NDK_DIR=${FDROID_NDK_DIR:-$NDK_DIR}

if [ "$1" == "fdroid" ] || [ "$2" == "fdroid" ]; then
  NDK="$FDROID_NDK_DIR/ndk-build"
else
  NDK="$NDK_DIR/ndk-build"
fi

if [ ! -f "$NDK" ]; then
    echo "-- NDK ERROR --"
    echo "[$NDK] NDK NOT FOUND, set librera_ndk_dir in $GRADLE_PROPERTIES"
    echo "----"
    exit 1
fi

if [ "$1" == "clean_ndk" ]; then
  rm -rf $MUPDF_JAVA/obj
  "$NDK" clean
fi

"$NDK" NDK_APPLICATION_MK=jni/Application.mk APP_ABI=armeabi-v7a APP_PLATFORM=android-24 &
"$NDK" NDK_APPLICATION_MK=jni/Application.mk APP_ABI=arm64-v8a   APP_PLATFORM=android-24 &
"$NDK" NDK_APPLICATION_MK=jni/Application.mk APP_ABI=x86         APP_PLATFORM=android-24 &
"$NDK" NDK_APPLICATION_MK=jni/Application.mk APP_ABI=x86_64      APP_PLATFORM=android-24
wait

# libs-nomupdf: every library of libs but libmupdf.so - the very same files, so a DjVu, a .doc,
# a .mobi or a comic is read by the same binary in both targets
rm -rf $MUPDF_JAVA/libs-nomupdf
for ABI in armeabi-v7a arm64-v8a x86 x86_64; do
  mkdir -p $MUPDF_JAVA/libs-nomupdf/$ABI
  cp -p $MUPDF_JAVA/libs/$ABI/*.so $MUPDF_JAVA/libs-nomupdf/$ABI/
  rm -f $MUPDF_JAVA/libs-nomupdf/$ABI/libmupdf.so
done
echo "=================="
echo "NDK:" "$NDK"
echo "APP_PLATFORM=android-24"

echo "=================="
echo "MUPDF:"$MUPDF_JAVA
echo "JNI:"$LIBS
echo "JNI without MuPDF:"$LIBS_NOMUPDF
echo "=================="
fi
