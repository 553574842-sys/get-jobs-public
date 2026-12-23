$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not (Test-Path 'front/node_modules/next')) {
    & corepack.cmd pnpm --dir front install --frozen-lockfile
    if (-not (Test-Path 'front/node_modules/next')) { throw 'Frontend dependency installation failed.' }
}
if (-not (Test-Path 'desktop/node_modules/electron/dist/electron.exe') -or -not (Test-Path 'desktop/node_modules/resedit/package.json')) {
    & npm.cmd ci --prefix desktop --no-fund --no-audit
    if ($LASTEXITCODE -ne 0) { throw 'Desktop dependency installation failed.' }
}
& node desktop/build.mjs
if ($LASTEXITCODE -ne 0) { throw 'Desktop build failed.' }
