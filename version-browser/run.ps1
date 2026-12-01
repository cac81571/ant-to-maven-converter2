$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
Write-Host "Compiling ProxyServer.java ..."
javac ProxyServer.java
Write-Host "Starting http://127.0.0.1:8765/  (Ctrl+C to stop)"
java ProxyServer 8765
