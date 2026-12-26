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
3. In this folder:

```
gradle test
gradle :app:run
gradle :app:packageMsi
```
