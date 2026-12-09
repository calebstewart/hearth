{
  description = "art.calebstew.launcher — a minimal Pixel-style Android launcher";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
    android-nixpkgs = {
      url = "github:tadfisher/android-nixpkgs/stable";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs =
    { nixpkgs, android-nixpkgs, ... }:
    let
      systems = [ "x86_64-linux" "aarch64-linux" ];

      # One headless JDK for Gradle and the SDK tools. android-nixpkgs would otherwise wrap
      # its tools with nixpkgs' full (GTK) JDK, a second JDK of ~700 MB with its dependencies.
      pkgsFor =
        system:
        import nixpkgs {
          inherit system;
          config.allowUnfree = true; # the Android SDK licences, as android-nixpkgs' own pkgs set
          overlays = [
            (final: _: {
              jdk = final.jdk21_headless;
              openjdk = final.jdk21_headless;
            })
          ];
        };
      forAllSystems = f: nixpkgs.lib.genAttrs systems (system: f system (pkgsFor system));

      # Keep in sync with compileSdk / buildToolsVersion in app/build.gradle.kts.
      buildToolsVersion = "37.0.0";
      sdkFor =
        pkgs: extra:
        (import "${android-nixpkgs}/default.nix" {
          inherit pkgs;
          channel = "stable";
        }).sdk
          (
            sdkPkgs:
            with sdkPkgs;
            [
              cmdline-tools-latest
              platform-tools
              build-tools-37-0-0
              platforms-android-37-2
            ]
            ++ extra sdkPkgs
          );

      # The emulator and a system image (~2.5 GB unpacked), only in the `emulator` shell: the
      # release smoke test and baseline profile generation (scripts/emulator.sh). x86_64 only,
      # since the emulator needs KVM. A google_atd image: small, and `adb root` works.
      # Keep EMULATOR_IMAGE in sync with the package.
      emulatorPackages = sdkPkgs: [
        sdkPkgs.emulator
        sdkPkgs.system-images-android-37-0-google-atd-x86-64
      ];
      emulatorImage = "system-images;android-37.0;google_atd;x86_64";

      shellFor =
        pkgs: androidSdk: extraEnv:
        let
          sdkRoot = "${androidSdk}/share/android-sdk";
          jdk = pkgs.jdk21_headless;
        in
        # No C compiler needed: Gradle, the SDK and gh are all prebuilt.
        pkgs.mkShellNoCC (
          {
            packages = [
              androidSdk
              jdk
              pkgs.gh
            ];

            JAVA_HOME = jdk.home;
            ANDROID_HOME = sdkRoot;
            ANDROID_SDK_ROOT = sdkRoot;

            # Gradle downloads a dynamically-linked aapt2 from Maven that cannot run on
            # NixOS; point AGP at the patched one shipped in the Nix-provided SDK.
            GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildToolsVersion}/aapt2";
          }
          // extraEnv
        );
    in
    {
      packages = forAllSystems (_: pkgs: { android-sdk = sdkFor pkgs (_: [ ]); });

      devShells = forAllSystems (
        system: pkgs:
        {
          default = shellFor pkgs (sdkFor pkgs (_: [ ])) { };
        }
        // nixpkgs.lib.optionalAttrs (system == "x86_64-linux") {
          # `nix develop .#emulator`: the default shell plus the emulator and a system image.
          emulator = shellFor pkgs (sdkFor pkgs emulatorPackages) { EMULATOR_IMAGE = emulatorImage; };
        }
      );
    };
}
