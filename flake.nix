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
      forAllSystems = f: nixpkgs.lib.genAttrs systems (system: f system nixpkgs.legacyPackages.${system});

      # Keep in sync with compileSdk / buildToolsVersion in app/build.gradle.kts.
      buildToolsVersion = "37.0.0";
      sdkFor =
        system:
        android-nixpkgs.sdk.${system} (
          sdkPkgs: with sdkPkgs; [
            cmdline-tools-latest
            platform-tools
            build-tools-37-0-0
            platforms-android-37-2
          ]
        );
    in
    {
      packages = forAllSystems (system: _: { android-sdk = sdkFor system; });

      devShells = forAllSystems (
        system: pkgs:
        let
          androidSdk = sdkFor system;
          sdkRoot = "${androidSdk}/share/android-sdk";
          jdk = pkgs.jdk21_headless;
        in
        {
          default = pkgs.mkShell {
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
          };
        }
      );
    };
}
