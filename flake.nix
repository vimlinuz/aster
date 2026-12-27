{
  description = "Aster Android development";
  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  outputs = { nixpkgs, ... }: let
    system = "x86_64-linux";
    pkgs = import nixpkgs {
      inherit system;
      config = { allowUnfree = true; android_sdk.accept_license = true; };
    };
    sdk = (pkgs.androidenv.composeAndroidPackages {
      platformVersions = [ "36" ];
      buildToolsVersions = [ "36.0.0" ];
      includeEmulator = false;
    }).androidsdk;
    home = "${sdk}/libexec/android-sdk";
  in {
    devShells.${system}.default = pkgs.mkShell {
      packages = [ pkgs.jdk21_headless sdk pkgs.unzip pkgs.python3 pkgs.ffmpeg-headless ];
      JAVA_HOME = pkgs.jdk21_headless.home;
      ANDROID_HOME = home;
      ANDROID_SDK_ROOT = home;
      GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${home}/build-tools/36.0.0/aapt2";
    };
  };
}
