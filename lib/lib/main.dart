name: Build APK
on:
  push:
    branches: [main]
  workflow_dispatch:
permissions:
  contents: write
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: subosito/flutter-action@v2
        with:
          channel: stable
      - name: Create Flutter project and copy our files
        run: |
          flutter create --org com.ebreading --project-name eb_reading --platforms android build_app
          cp pubspec.yaml build_app/pubspec.yaml
          rm -rf build_app/lib build_app/test build_app/assets
          cp -r lib build_app/lib
          cp -r assets build_app/assets
          cp android_overrides/AndroidManifest.xml build_app/android/app/src/main/AndroidManifest.xml
          mkdir -p build_app/android/app/src/main/kotlin/com/ebreading/eb_reading
          cp android_overrides/MainActivity.kt android_overrides/WaListenerService.kt build_app/android/app/src/main/kotlin/com/ebreading/eb_reading/
          for f in build_app/android/app/build.gradle build_app/android/app/build.gradle.kts; do
            if [ -f "$f" ]; then
              sed -i 's/minSdk = flutter.minSdkVersion/minSdk = 26/; s/minSdkVersion flutter.minSdkVersion/minSdkVersion 26/' "$f"
            fi
          done
      - name: Fixed signing key (so every new APK installs over the old one)
        run: |
          mkdir -p ~/.android
          base64 -d keystore.b64 > ~/.android/debug.keystore
      - name: Build
        working-directory: build_app
        run: |
          flutter pub get
          flutter build apk --release
      - name: Publish APK
        uses: softprops/action-gh-release@v2
        with:
          tag_name: build-${{ github.run_number }}
          name: EB Reading build ${{ github.run_number }}
          files: build_app/build/app/outputs/flutter-apk/app-release.apk
