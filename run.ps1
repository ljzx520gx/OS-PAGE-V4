$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$jar = Join-Path $root "dist\PageLabV4.jar"
if (-not (Test-Path -LiteralPath $jar)) {
    & (Join-Path $root "build.ps1")
}
& java -jar $jar
