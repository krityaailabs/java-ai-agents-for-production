# Asks the assistant a question and keeps the conversation going.
#   .\ask.ps1 1042 "Why is the newest bill higher than the one before?"
#   .\ask.ps1 new        the next question starts a new conversation
# The id of the conversation is kept in the file .conversation, next to this script.
param([string]$Customer, [string]$Question)
$file = Join-Path $PSScriptRoot ".conversation"
if ($Customer -eq "new") {
    Remove-Item $file -ErrorAction SilentlyContinue
    "The next question starts a new conversation."
    exit
}
if (-not $Question) {
    'usage: .\ask.ps1 <customer id> "<question>"   or   .\ask.ps1 new'
    exit 1
}
$body = [ordered]@{ customerId = [int]$Customer; question = $Question }
if (Test-Path $file) { $body.conversation = (Get-Content $file -Raw).Trim() }
$bytes = [Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json))
try {
    $reply = Invoke-WebRequest -Uri "http://localhost:8080/assist" -Method Post -Body $bytes `
        -ContentType "application/json; charset=utf-8" -UseBasicParsing
    $reply.Content
    "HTTP " + [int]$reply.StatusCode
    $id = ($reply.Content | ConvertFrom-Json).conversation
    if ($id) { Set-Content -Path $file -Value $id }
}
catch {
    if ($_.Exception.Response) { "HTTP " + [int]$_.Exception.Response.StatusCode } else { $_.Exception.Message }
}
