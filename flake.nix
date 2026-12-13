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
        in
        {
          default = pkgs.mkShell {
            packages = [
              androidSdk
              jdk
              (pkgs.gradle.override { java = jdk; })
              pkgs.kotlin
              pkgs.ktlint
              pkgs.android-studio
            ];

            ANDROID_HOME = sdkRoot;
            ANDROID_SDK_ROOT = sdkRoot;
            JAVA_HOME = jdk.home;

            # Gradle downloads a dynamically linked aapt2 that does not run on
            # NixOS; point it at the one from the Nix-provided SDK instead.
            GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildToolsVersion}/aapt2";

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
