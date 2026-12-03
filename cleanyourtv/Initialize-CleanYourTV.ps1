<#
.SYNOPSIS
    Pripravi Windows PC za CleanYourTV (faze 0-3): orodja, repozitorij, Python venv,
    povezava s TV-jem in varnostna kopija stanja TV-ja.

.DESCRIPTION
    Na TV-ju NE spremeni nicesar: samo bere (pm list packages, settings get, screenshot).
    Na PC-ju lahko namesti Git in Python prek winget (vsakic vprasa, -WhatIf pokaze plan).

    Koraki:
      1. Preveri/namesti Git in Python 3 (winget).
      2. Klonira github.com/Gathin23/cleanyourtv (ali uporabi obstojeco kopijo).
      3. Ustvari tools\venv in namesti tools\requirements.txt.
      4. Preveri, da TV odgovarja na vratih 5555.
      5. tv.py --probe (na TV-ju potrdi "Allow USB debugging?").
      6. Varnostna kopija na Namizje + kopija seznama examples\tcl-40s5400a\debloat.txt v moj-tv.txt.

    Pisano za Windows PowerShell 5.1, ker so tudi skripte v repozitoriju 5.1 (powershell -File).

.PARAMETER TvHost
    IP naslov TV-ja (Settings -> Network & Internet).

.PARAMETER RepoPath
    Kam klonirati repozitorij. Privzeto %USERPROFILE%\cleanyourtv.

.PARAMETER BackupRoot
    Mapa za varnostno kopijo. Privzeto Namizje.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\Initialize-CleanYourTV.ps1 -TvHost 192.168.1.50 -WhatIf
    Pokaze, kaj bi naredil, brez sprememb.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\Initialize-CleanYourTV.ps1 -TvHost 192.168.1.50
#>
[CmdletBinding(SupportsShouldProcess = $true, ConfirmImpact = 'Medium')]
param(
    [Parameter(Mandatory = $true)]
    [ValidateScript({ [System.Net.IPAddress]::TryParse($_, [ref]$null) })]
    [string]$TvHost,

    [ValidateNotNullOrEmpty()]
    [string]$RepoPath = (Join-Path $env:USERPROFILE 'cleanyourtv'),

    [ValidateNotNullOrEmpty()]
    [string]$BackupRoot = [Environment]::GetFolderPath('Desktop')
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = New-Object System.Text.UTF8Encoding $false

function Write-Step([string]$Text) { Write-Host "`n=== $Text" -ForegroundColor Cyan }

function Update-SessionPath {
    $machine = [Environment]::GetEnvironmentVariable('Path', 'Machine')
    $user = [Environment]::GetEnvironmentVariable('Path', 'User')
    $env:Path = "$machine;$user"
}

function Install-ToolIfMissing {
    # High: winget namestitev vedno vprasa za potrditev.
    [CmdletBinding(SupportsShouldProcess = $true, ConfirmImpact = 'High')]
    param([string]$Command, [string]$WingetId, [string]$Name, [switch]$SkipCheck)
    if (-not $SkipCheck -and (Get-Command $Command -ErrorAction SilentlyContinue)) {
        Write-Host "$Name je ze namescen."
        return
    }
    if (-not (Get-Command winget -ErrorAction SilentlyContinue)) {
        throw "$Name manjka in winget ni na voljo. Namesti $Name rocno in pozeni skripto znova."
    }
    if ($PSCmdlet.ShouldProcess($Name, "winget install --id $WingetId")) {
        winget install --id $WingetId -e --accept-source-agreements --accept-package-agreements
        if ($LASTEXITCODE -ne 0) { throw "winget ni namestil $Name (koda $LASTEXITCODE)." }
        Update-SessionPath
    }
}

# 1. Orodja --------------------------------------------------------------
Write-Step '1/6 Git in Python'
Install-ToolIfMissing -Command 'git' -WingetId 'Git.Git' -Name 'Git'
# 'python' je na Windows lahko le bliznjica v Microsoft Store: preveri, da res tece.
# Namestitveni program privzeto ne doda python v PATH, zato najprej poskusi zaganjalnik 'py'.
function Get-Python3 {
    foreach ($candidate in @(@('py', '-3'), @('python'))) {
        try {
            $exe = $candidate[0]; $rest = @($candidate | Select-Object -Skip 1)
            $v = & $exe @rest --version 2>&1
            if ($LASTEXITCODE -eq 0 -and "$v" -match 'Python 3') { return ,$candidate }
        } catch { }
    }
    return $null
}
$python3 = Get-Python3
if (-not $python3) {
    Install-ToolIfMissing -Command 'python' -WingetId 'Python.Python.3.12' -Name 'Python 3' -SkipCheck
    $python3 = Get-Python3
    if (-not $python3 -and -not $WhatIfPreference) { throw 'Python 3 je namescen, a ga ne najdem. Zapri in odpri PowerShell ter pozeni skripto znova.' }
}
if ($WhatIfPreference) { Write-Host "`n-WhatIf: koraki 2-6 se ne izvedejo."; return }

# 2. Repozitorij ---------------------------------------------------------
Write-Step '2/6 Repozitorij'
if (Test-Path (Join-Path $RepoPath '.git')) {
    $origin = git -C $RepoPath config --get remote.origin.url
    if ($origin -notmatch 'github\.com/Gathin23/cleanyourtv') { throw "$RepoPath ni klon cleanyourtv ($origin). Izberi drug -RepoPath." }
    Write-Host "Obstojeca kopija: $RepoPath (ne posodabljam samodejno)."
} elseif (Test-Path $RepoPath) {
    throw "$RepoPath ze obstaja in ni git repozitorij. Izberi drug -RepoPath."
} elseif ($PSCmdlet.ShouldProcess($RepoPath, 'git clone')) {
    git clone https://github.com/Gathin23/cleanyourtv $RepoPath
    if ($LASTEXITCODE -ne 0) { throw 'git clone ni uspel.' }
}
Set-Location $RepoPath
Write-Host "Commit: $(git rev-parse --short HEAD)"

# 3. venv ----------------------------------------------------------------
Write-Step '3/6 Python venv'
$py = Join-Path $RepoPath 'tools\venv\Scripts\python.exe'
if (-not (Test-Path $py)) {
    if ($PSCmdlet.ShouldProcess('tools\venv', 'python -m venv + pip install')) {
        $exe = $python3[0]; $rest = @($python3 | Select-Object -Skip 1)
        & $exe @rest -m venv tools\venv
        if ($LASTEXITCODE -ne 0) { throw 'venv ni uspel.' }
    }
}
& $py -m pip install --disable-pip-version-check -q -r tools\requirements.txt
if ($LASTEXITCODE -ne 0) { throw 'pip install ni uspel.' }

# 4. Dosegljivost TV-ja --------------------------------------------------
Write-Step "4/6 TV $TvHost`:5555"
$tcp = Test-NetConnection -ComputerName $TvHost -Port 5555 -WarningAction SilentlyContinue
if (-not $tcp.TcpTestSucceeded) {
    throw "TV ne odgovarja na $TvHost`:5555. Preveri IP, da je TV prizgan in da je USB debugging vklopljen."
}
$env:TV_HOST = $TvHost

# 5. Probe ---------------------------------------------------------------
Write-Step '5/6 Povezava (na TV-ju potrdi "Allow USB debugging?" + Always allow)'
& $py -I tools\tv.py --probe
if ($LASTEXITCODE -ne 0) { throw 'tv.py --probe ni uspel. Si potrdil prompt na TV-ju? Pozeni skripto znova.' }

# 6. Varnostna kopija ----------------------------------------------------
Write-Step '6/6 Varnostna kopija (samo branje)'
$bk = Join-Path $BackupRoot ("TCL-backup-{0}" -f (Get-Date -Format 'yyyyMMdd-HHmm'))
New-Item -ItemType Directory -Path $bk -Force | Out-Null
$reads = [ordered]@{
    'probe.txt'       = '--probe'
    'enabled.txt'     = 'pm list packages -e'
    'disabled.txt'    = 'pm list packages -d'
    'screensaver.txt' = 'settings get secure screensaver_components'
    'home.txt'        = 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
    # Brez dvojnih narekovajev: PowerShell 5.1 jih v argumentih za zunanje programe pokvari.
    'meminfo.txt'     = 'cat /proc/meminfo'
    'wifi-owner.txt'  = 'dumpsys wifi | grep cname='
}
foreach ($file in $reads.Keys) {
    $arg = $reads[$file]
    & $py -I tools\tv.py $arg | Out-File -Encoding utf8 (Join-Path $bk $file)
}
# screencap je prazen, ce je na zaslonu HDMI vir: prej pritisni Home.
& $py -I tools\tv.py --screenshot (Join-Path $bk 'pred.png')
if ($LASTEXITCODE -ne 0) { Write-Warning 'Screenshot ni uspel (na TV-ju pritisni Home in ga ponovi rocno). Ostalo je shranjeno.' }

$list = Join-Path $RepoPath 'moj-tv.txt'
if (-not (Test-Path $list)) { Copy-Item 'examples\tcl-40s5400a\debloat.txt' $list }
Copy-Item $list $bk

Write-Host "`nVarnostna kopija: $bk" -ForegroundColor Green
Get-ChildItem $bk | Format-Table Name, Length -AutoSize
$empty = Get-ChildItem $bk -File | Where-Object { $_.Length -lt 5 -and $_.Name -ne 'wifi-owner.txt' }
if ($empty) { Write-Warning "Prazne datoteke: $($empty.Name -join ', '). Poslji mi izpis, preden nadaljujes." }

Write-Host @"

KONEC priprave. Na TV-ju se ni nic spremenilo.
Naslednje:
  1. Poslji mi vsebino $bk\probe.txt, meminfo.txt in wifi-owner.txt.
  2. Uredi seznam: notepad "$list"  (faza 4 v navodilih)
  3. Debloat (spreminja TV) pozenes sele po pregledu:
     cd "$RepoPath"
     powershell -ExecutionPolicy Bypass -File tools\disable.ps1 -TvHost $TvHost .\moj-tv.txt
"@
