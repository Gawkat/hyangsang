#!/usr/bin/env bash
# Builds the minimal ONNX Runtime AAR the app reads Supertonic with: arm64 only, with only the
# operators in required_operators_and_types.config, and without ONNX Runtime's telemetry.
#
#   tools/supertonic/build_onnxruntime.sh <onnxruntime source> <output dir>
#
# The source is a checkout of microsoft/onnxruntime at the tag in ORT_VERSION. Needs ANDROID_HOME,
# ANDROID_NDK_HOME (NDK r28), Java 17 for ONNX Runtime's Gradle build, and Python with the packages
# in build-requirements.txt. Runs on Linux, as in .github/workflows/supertonic.yml.
set -euo pipefail

ORT_VERSION=1.32.0
# Raised when the build changes but ONNX Runtime doesn't
BUILD_REVISION=1
ABI=arm64-v8a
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

python3 "$src/tools/ci_build/build.py" \
    --build_dir "$build/$ABI" \
    --config MinSizeRel \
    --android \
    --android_abi "$ABI" \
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
    --parallel

# Packaged the way ONNX Runtime's own build_aar_package.py does, which can't be used as it is:
# it fetches dependencies from Microsoft's internal vcpkg cache
jnilibs="$build/jnilibs"
mkdir -p "$jnilibs/$ABI"
cp "$build/$ABI/MinSizeRel/libonnxruntime.so" "$build/$ABI/MinSizeRel/libonnxruntime4j_jni.so" "$jnilibs/$ABI/"
gradle=(
    ./gradlew --no-daemon
    -b=build-android.gradle -c=settings-android.gradle
    "-DjniLibsDir=$jnilibs"
    "-DbuildDir=$build/aar"
    "-DheadersDir=$build/$ABI/MinSizeRel/android/headers"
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
unzip -l "$out/$name.aar" | grep '\.so$'
cat "$out/$name.aar.sha256"
