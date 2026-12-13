{
  description = "nfvid Android development environment";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  };

  outputs =
    { self, nixpkgs }:
    let
      systems = [ "x86_64-linux" ];
      forAllSystems = f: nixpkgs.lib.genAttrs systems (system: f system);

      # Keep these in sync with the Gradle build (compileSdk, buildToolsVersion).
      platformVersion = "37.2";
      buildToolsVersion = "37.0.0";

      # Android TV 14. Keep in sync with minSdk/targetSdk in app/build.gradle.kts.
      tvPlatformVersion = "34";

      # What third_party/nextlib (FFmpeg software decoders) builds with: its
      # gradle/libs.versions.toml (ndk, cmake, androidCompileSdk) and the
      # build-tools its Android Gradle plugin defaults to.
      nextlib = {
        platformVersion = "36";
        buildToolsVersion = "36.0.0";
        ndkVersion = "25.2.9519653";
        cmakeVersion = "3.22.1";
      };

      pkgsFor =
        system:
        import nixpkgs {
          inherit system;
          config = {
            allowUnfree = true;
            android_sdk.accept_license = true;
          };
        };
    in
    {
      devShells = forAllSystems (
        system:
        let
          pkgs = pkgsFor system;
          jdk = pkgs.jdk21;

          # `full` adds what is only needed interactively: the Android TV
          # emulator and its system image, SDK sources and Android Studio.
          # CI uses the lean variant, which is several GB smaller.
          mkDevShell =
            { full }:
            let
              androidComposition = pkgs.androidenv.composeAndroidPackages {
                platformVersions = [
                  platformVersion
                  nextlib.platformVersion
                ]
                ++ pkgs.lib.optional full tvPlatformVersion;
                buildToolsVersions = [
                  buildToolsVersion
                  "35.0.0"
                  nextlib.buildToolsVersion
                ];
                includeEmulator = full;
                includeSystemImages = full;
                # Android TV emulator image (only published as x86 for API 34).
                systemImageTypes = [ "android-tv" ];
                abiVersions = [ "x86" ];
                includeSources = full;
                # The FFmpeg decoders (third_party/nextlib) are native code.
                includeNDK = true;
                ndkVersions = [ nextlib.ndkVersion ];
                cmakeVersions = [ nextlib.cmakeVersion ];
              };

              androidSdk = androidComposition.androidsdk;
              sdkRoot = "${androidSdk}/libexec/android-sdk";

              # Gradle downloads a dynamically linked aapt2 from Maven that does not
              # run on NixOS; point AGP at the one from the Nix-provided SDK instead.
              aapt2 = "${sdkRoot}/build-tools/${buildToolsVersion}/aapt2";

              # Android Studio runs Gradle through the tooling API, which ignores
              # GRADLE_OPTS. Gradle also reads project properties from
              # ORG_GRADLE_PROJECT_<name> variables in the daemon's environment, but
              # this name contains dots, so it cannot be exported from the shell:
              # set it with env(1) when starting Studio.
              androidStudio = pkgs.writeShellScriptBin "android-studio" ''
                exec env "ORG_GRADLE_PROJECT_android.aapt2FromMavenOverride=${aapt2}" \
                  ${pkgs.android-studio}/bin/android-studio "$@"
              '';
            in
            pkgs.mkShell {
              packages = [
                androidSdk
                jdk
                (pkgs.gradle.override { java = jdk; })
                pkgs.kotlin
                pkgs.ktlint
                # Native build of FFmpeg and friends (third_party/nextlib/ffmpeg/setup.sh).
                pkgs.curl
                pkgs.gnumake
                pkgs.pkg-config
                pkgs.meson
                pkgs.ninja
                pkgs.nasm
                pkgs.python3
                pkgs.gperf
                pkgs.rsync
              ]
              ++ pkgs.lib.optional full androidStudio;

              ANDROID_HOME = sdkRoot;
              ANDROID_SDK_ROOT = sdkRoot;
              JAVA_HOME = jdk.home;

              # Command-line Gradle builds (the Studio wrapper above covers the IDE).
              GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${aapt2}";

              shellHook = ''
                # Make Android Studio and Gradle agree on the SDK location.
                echo "sdk.dir=${sdkRoot}" > local.properties
                export PATH="${sdkRoot}/platform-tools:${sdkRoot}/emulator:$PATH"
              '';
            };
        in
        {
          default = mkDevShell { full = true; };
          ci = mkDevShell { full = false; };
        }
      );

      formatter = forAllSystems (system: (pkgsFor system).nixfmt);
    };
}
