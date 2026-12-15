#!/usr/bin/env bash
# Builds the minimal ONNX Runtime AAR the app reads Supertonic with: for 64-bit and 32-bit ARM,
# with only the operators in required_operators_and_types.config, and without ONNX Runtime's
# telemetry. The app only offers Supertonic on 64-bit phones, but an APK with native code for some
# ABIs can't be installed on others, so 32-bit phones need the library to install the app at all.
#
#   tools/supertonic/build_onnxruntime.sh <onnxruntime source> <output dir>
#
# The source is a checkout of microsoft/onnxruntime at the tag in ORT_VERSION. Needs ANDROID_HOME,
# ANDROID_NDK_HOME (NDK r28), Java 17 for ONNX Runtime's Gradle build, and Python with the packages
# in build-requirements.txt. Runs on Linux, as in .github/workflows/supertonic.yml.
set -euo pipefail

ORT_VERSION=1.32.0
# Raised when the build changes but ONNX Runtime doesn't
BUILD_REVISION=2
ABIS=(arm64-v8a armeabi-v7a)
MIN_SDK=26
TARGET_SDK=36

src=$(realpath "$1")
out=$(realpath -m "$2")
here=$(dirname "$(realpath "$0")")
build="$src/build/hyangsang"
name="onnxruntime-android-minimal-$ORT_VERSION-$BUILD_REVISION"

actual=$(cat "$src/VERSION_NUMBER")
if [[ "$actual" != "$ORT_VERSION" ]]; then
    echo "The source is ONNX Runtime $actual, not $ORT_VERSION" >&2
    exit 1
fi

# Packaged the way ONNX Runtime's own build_aar_package.py does, which can't be used as it is:
# it fetches dependencies from Microsoft's internal vcpkg cache
jnilibs="$build/jnilibs"
# ONNX Runtime's tests are left out: --skip_tests only skips running them, and some don't compile
# for 32-bit ARM
for abi in "${ABIS[@]}"; do
    python3 "$src/tools/ci_build/build.py" \
        --build_dir "$build/$abi" \
        --config MinSizeRel \
        --android \
        --android_abi "$abi" \
        --android_api "$MIN_SDK" \
        --android_sdk_path "$ANDROID_HOME" \
        --android_ndk_path "$ANDROID_NDK_HOME" \
        --cmake_generator Ninja \
        --minimal_build \
        --disable_ml_ops \
        --include_ops_by_config "$here/required_operators_and_types.config" \
        --enable_reduced_operator_type_support \
        --no_telemetry \
        --enable_lto \
        --build_java \
        --build_shared_lib \
        --skip_tests \
        --cmake_extra_defines onnxruntime_BUILD_UNIT_TESTS=OFF \
        --parallel
    mkdir -p "$jnilibs/$abi"
    cp "$build/$abi/MinSizeRel/libonnxruntime.so" "$build/$abi/MinSizeRel/libonnxruntime4j_jni.so" "$jnilibs/$abi/"
done

gradle=(
    ./gradlew --no-daemon
    -b=build-android.gradle -c=settings-android.gradle
    "-DjniLibsDir=$jnilibs"
    "-DbuildDir=$build/aar"
    "-DheadersDir=$build/${ABIS[0]}/MinSizeRel/android/headers"
    "-DpublishDir=$build/aar_out"
    "-DminSdkVer=$MIN_SDK"
    "-DtargetSdkVer=$TARGET_SDK"
    -DENABLE_TRAINING_APIS=0
)
# Separate runs, as build_aar_package.py does: in one, Gradle rejects how its tasks depend on
# each other. The AAR is taken from the build, so it isn't published to a Maven folder.
(cd "$src/java" && "${gradle[@]}" clean && "${gradle[@]}" assembleRelease)

aar="$build/aar/outputs/aar/onnxruntime-release.aar"
if [[ ! -f "$aar" ]]; then
    echo "Gradle made no AAR" >&2
    exit 1
fi
# Telemetry would add a provider and the INTERNET permission to the app's manifest
if unzip -p "$aar" AndroidManifest.xml | grep -q -i telemetry; then
    echo "The AAR still has ONNX Runtime's telemetry" >&2
    exit 1
fi

mkdir -p "$out"
cp "$aar" "$out/$name.aar"
(cd "$out" && sha256sum "$name.aar" > "$name.aar.sha256")
libs=$(unzip -l "$out/$name.aar" | grep '\.so$')
echo "$libs"
for abi in "${ABIS[@]}"; do
    if ! grep -q "jni/$abi/libonnxruntime.so" <<< "$libs"; then
        echo "The AAR has no library for $abi" >&2
        exit 1
    fi
done
cat "$out/$name.aar.sha256"
