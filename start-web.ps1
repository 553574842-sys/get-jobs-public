$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
node desktop/web.cjs --source
