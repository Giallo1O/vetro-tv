# Disattiva sulla TV le app elencate in app-disattivate.txt (restano installate; vedi ripristina-app.ps1).
# Uso: . .\env.ps1; .\scripts\debloat.ps1 -Tv <IP_TV>:5555
param([Parameter(Mandatory)][string]$Tv)
$apps = Get-Content "$PSScriptRoot\app-disattivate.txt" | ForEach-Object { ($_ -split '#')[0].Trim() } | Where-Object { $_ }
foreach ($p in $apps) { "{0,-36} {1}" -f $p, (adb -s $Tv shell pm disable-user --user 0 $p) }
