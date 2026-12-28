# Prepares the two Windows-only parts: mpv's video library and the browser-check window.
# Needs 7-Zip and the .NET SDK. Run from the project folder.
$ErrorActionPreference = "Stop"
$target = "app/resources/windows-x64"
New-Item -ItemType Directory -Force $target | Out-Null

$name = "mpv-dev-x86_64-20261210-git-afd386480c.7z"
$hash = "9f7cb0c52e4e1297aa5ab2e33fe59273b81646a8d93b9361042d8d4c875d3af5"
$archive = Join-Path ([IO.Path]::GetTempPath()) $name
Invoke-WebRequest "https://github.com/shinchiro/mpv-winbuild-cmake/releases/download/20261210/$name" -OutFile $archive
if ((Get-FileHash $archive -Algorithm SHA256).Hash -ne $hash) { throw "The mpv download does not match its expected checksum" }
7z e $archive "-o$target" "libmpv-2.dll" -y | Out-Null
if (-not (Test-Path "$target/libmpv-2.dll")) { throw "libmpv-2.dll was not in the archive" }

dotnet build browser-helper/browser-helper.csproj -c Release -o "$target/browser"
if ($LASTEXITCODE -ne 0) { throw "The browser window did not build" }
# The licence of the WebView2 SDK travels with the program.
New-Item -ItemType Directory -Force "$target/licences" | Out-Null
$packages = if ($env:NUGET_PACKAGES) { $env:NUGET_PACKAGES } else { "$env:USERPROFILE/.nuget/packages" }
$licence = Get-ChildItem -Recurse "$packages/microsoft.web.webview2" -Filter "LICENSE*" | Select-Object -First 1
if (-not $licence) { throw "The WebView2 licence was not found" }
Copy-Item $licence.FullName "$target/licences/WebView2.txt"
Get-Content "$target/licences/WebView2.txt" -TotalCount 12
Get-ChildItem -Recurse $target | Select-Object FullName, Length | Format-Table -AutoSize
