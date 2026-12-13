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

          androidComposition = pkgs.androidenv.composeAndroidPackages {
            platformVersions = [
              platformVersion
              tvPlatformVersion
            ];
            buildToolsVersions = [
              buildToolsVersion
              "35.0.0"
            ];
            includeEmulator = true;
            includeSystemImages = true;
            # Android TV emulator image (only published as x86 for API 34).
            systemImageTypes = [ "android-tv" ];
            abiVersions = [ "x86" ];
            includeSources = true;
            includeNDK = false;
          };

          androidSdk = androidComposition.androidsdk;
          sdkRoot = "${androidSdk}/libexec/android-sdk";

          jdk = pkgs.jdk21;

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
        {
          default = pkgs.mkShell {
            packages = [
              androidSdk
              jdk
              (pkgs.gradle.override { java = jdk; })
              pkgs.kotlin
              pkgs.ktlint
              androidStudio
            ];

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
        }
      );

      formatter = forAllSystems (system: (pkgsFor system).nixfmt-rfc-style);
    };
}
