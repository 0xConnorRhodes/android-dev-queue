# Build shell for this repo: JDK 17 + a composed Android SDK
# (platform 35, build-tools 35.0.0).
# Usage:
#
#   nix-shell --run './gradlew :app:assembleDebug'
#   nix-shell --run './gradlew :app:testDebugUnitTest'
#
# APK out: app/build/outputs/apk/debug/app-debug.apk
let
  nixpkgs = builtins.fetchTarball {
    url = "https://github.com/NixOS/nixpkgs/archive/b1b875982b17dabde9b4a37f3e229e74913e6db3.tar.gz";
  };
  pkgs = import nixpkgs {
    system = "x86_64-linux";
    config = {
      allowUnfree = true;
      android_sdk.accept_license = true;
    };
  };
  androidComposition = pkgs.androidenv.composeAndroidPackages {
    buildToolsVersions = [ "35.0.0" ];
    platformVersions = [ "35" ];
    includeEmulator = false;
    includeSystemImages = false;
    includeSources = false;
    includeNDK = false;
  };
in
pkgs.mkShell {
  buildInputs = [
    pkgs.temurin-bin-17
    pkgs.gradle
    androidComposition.androidsdk
  ];
  # Robolectric's bundled native libs (conscrypt) are extracted to /tmp and
  # dlopened; without libstdc++ on the loader path every JVM test dies with
  # UnsatisfiedLinkError.
  LD_LIBRARY_PATH = "${pkgs.gcc.cc.lib}/lib";
  JAVA_HOME = "${pkgs.temurin-bin-17}";
  ANDROID_HOME = "${androidComposition.androidsdk}/libexec/android-sdk";
  ANDROID_SDK_ROOT = "${androidComposition.androidsdk}/libexec/android-sdk";
  # Debug keystore lives here and must persist across wipes or upgrades:
  # debug-signed APK upgrades fail with signature mismatches otherwise.
  shellHook = ''
    export ANDROID_USER_HOME="$HOME/.android"
  '';
}
