# Project-local toolchain, like a Python venv. Usage: source env.sh
# Nothing is installed system-wide; everything lives in ../toolchain.
_here="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" && pwd)"
export LINKSORTER_TOOLCHAIN="${LINKSORTER_TOOLCHAIN:-$_here/../toolchain}"
export JAVA_HOME="$LINKSORTER_TOOLCHAIN/jdk/Contents/Home"
export ANDROID_HOME="$LINKSORTER_TOOLCHAIN/sdk"
export GRADLE_USER_HOME="$LINKSORTER_TOOLCHAIN/gradle-home"
# Keep emulator settings and virtual phones in the toolchain too, not in ~/.android.
export ANDROID_USER_HOME="$LINKSORTER_TOOLCHAIN/android-user-home"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
export PATH="$JAVA_HOME/bin:$LINKSORTER_TOOLCHAIN/gradle-8.7/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
echo "linksorter env: java=$(java -version 2>&1 | head -1)"
