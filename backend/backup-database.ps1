param(
    [string]$DatabasePath = "./data/shopsphere_dev",
    [string]$BackupDirectory = "../backups"
)

$ErrorActionPreference = "Stop"

$backendDirectory = Split-Path -Parent $MyInvocation.MyCommand.Path
Push-Location $backendDirectory
try {
    $backupRoot = [System.IO.Path]::GetFullPath($BackupDirectory)
    New-Item -ItemType Directory -Path $backupRoot -Force | Out-Null

    $h2Jar = Get-ChildItem (Join-Path $env:USERPROFILE ".m2\repository\com\h2database\h2") -Filter "h2-*.jar" -Recurse |
        Sort-Object FullName -Descending |
        Select-Object -First 1
    if (-not $h2Jar) {
        throw "H2 dependency was not found in the local Maven repository. Build the backend once, then retry."
    }

    $timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
    $backupPath = Join-Path $backupRoot "shopsphere_$timestamp.zip"
    $sqlPath = $backupPath.Replace("'", "''")
    $jdbcUrl = "jdbc:h2:file:$DatabasePath;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE"

    & java -cp $h2Jar.FullName org.h2.tools.Shell -url $jdbcUrl -user sa -sql "BACKUP TO '$sqlPath';"
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $backupPath)) {
        throw "H2 backup failed."
    }

    Get-Item -LiteralPath $backupPath | Select-Object FullName, Length, LastWriteTime
}
finally {
    Pop-Location
}
