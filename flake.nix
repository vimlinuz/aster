{
  description = "Aster Android development";
  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  inputs.treefmt-nix.url = "github:numtide/treefmt-nix";
  inputs.treefmt-nix.inputs.nixpkgs.follows = "nixpkgs";
  outputs =
    {
      self,
      nixpkgs,
      treefmt-nix,
      ...
    }:
    let
      system = "x86_64-linux";
      pkgs = import nixpkgs {
        inherit system;
        config = {
          allowUnfree = true;
          android_sdk.accept_license = true;
        };
      };
      formatting = treefmt-nix.lib.evalModule pkgs ./treefmt.nix;
      buildToolsVersion = "36.0.0";
      sdk =
        (pkgs.androidenv.composeAndroidPackages {
          platformVersions = [ "37.1" ];
          buildToolsVersions = [ buildToolsVersion ];
          includeEmulator = false;
        }).androidsdk;
      home = "${sdk}/libexec/android-sdk";
      buildTools = "${home}/build-tools/${buildToolsVersion}";
    in
    {
      formatter.${system} = formatting.config.build.wrapper;
      checks.${system}.formatting = formatting.config.build.check self;
      devShells.${system}.default = pkgs.mkShell {
        packages = [
          formatting.config.build.wrapper
          pkgs.jdk21_headless
          sdk
          pkgs.unzip
          pkgs.python3
          pkgs.skills
          pkgs.ffmpeg-headless
        ];
        JAVA_HOME = pkgs.jdk21_headless.home;
        ANDROID_HOME = home;
        ANDROID_SDK_ROOT = home;
        shellHook = ''
          export PATH="${buildTools}:$PATH"
        '';
        GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${buildTools}/aapt2";
      };
    };
}
