# Requires pg_dump (PostgreSQL client). Use a direct Neon connection URL.
param([string]$Destination = "$HOME\GatherLens-private-backups")
$ErrorActionPreference = "Stop"
if (-not $env:DATABASE_URL) { throw "Set DATABASE_URL privately with the direct Neon connection string." }
$uri = [Uri]$env:DATABASE_URL
if ($uri.Scheme -notin @("postgresql","postgres")) { throw "Expected PostgreSQL URI" }
$parts = $uri.UserInfo.Split(':',2)
if ($parts.Count -ne 2) { throw "Missing DB user/password" }
$keys = @("PGHOST","PGPORT","PGUSER","PGPASSWORD","PGDATABASE","PGSSLMODE")
$previous = @{}
foreach ($k in $keys) { $previous[$k] = [Environment]::GetEnvironmentVariable($k,"Process") }
New-Item -ItemType Directory -Force -Path $Destination | Out-Null
$file = Join-Path $Destination ("gatherlens-" + (Get-Date -Format "yyyyMMdd-HHmmss") + ".dump")
try {
  $env:PGHOST = $uri.Host
  $env:PGPORT = if ($uri.Port -gt 0) { $uri.Port.ToString() } else { "5432" }
  $env:PGUSER = [Uri]::UnescapeDataString($parts[0])
  $env:PGPASSWORD = [Uri]::UnescapeDataString($parts[1])
  $env:PGDATABASE = [Uri]::UnescapeDataString($uri.AbsolutePath.TrimStart('/'))
  $env:PGSSLMODE = "require"
  pg_dump --format=custom --no-owner --no-privileges --file="$file"
  if ($LASTEXITCODE -ne 0) { Remove-Item "$file" -ErrorAction SilentlyContinue; throw "Backup failed" }
  pg_restore --list "$file" | Out-Null
  if ($LASTEXITCODE -ne 0) { throw "Backup validation failed" }
  Write-Host "Backup created; encrypt and store privately: $file"
} finally {
  foreach ($k in $keys) { [Environment]::SetEnvironmentVariable($k,$previous[$k],"Process") }
}
