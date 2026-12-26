# Building

## With GitHub Actions (recommended, nothing to install)
1. Push this folder to a GitHub repository.
2. Open the repository's **Actions** tab and select the newest "Build Windows app" run.
3. When it has a green tick, download **KurobaEx-Desktop-installers** at the bottom of the page.
4. Unzip it and run the `.msi` file.

To run without installing, download **KurobaEx-Desktop-portable** instead, unzip it, and run `KurobaEx Desktop.exe` inside the `KurobaEx Desktop` folder.

## On your own Windows PC
1. In PowerShell: `winget install EclipseAdoptium.Temurin.21.JDK`
2. Install Gradle 8.14.3 from https://gradle.org/releases/ and add its `bin` folder to PATH.
3. Install 7-Zip and the .NET SDK (`winget install 7zip.7zip Microsoft.DotNet.SDK.10`), and make sure `7z` is on PATH.
4. In this folder:

```
./scripts/windows-parts.ps1
gradle test
gradle :app:run
gradle :app:packageMsi
```
