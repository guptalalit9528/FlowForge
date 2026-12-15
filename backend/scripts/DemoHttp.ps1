function Invoke-DemoApi {
    param([string]$Method, [string]$Path, [string]$Token = '', $Body = $null,
          [int]$Expected = 200, [switch]$Idempotent)
    $headers = @{}
    if ($Token) { $headers.Authorization = "Bearer $Token" }
    if ($Idempotent) { $headers['Idempotency-Key'] = [guid]::NewGuid().ToString('N') }
    $parameters = @{ Uri = "$($BaseUrl.TrimEnd('/'))/api/v1$Path"; Method = $Method
                     Headers = $headers; UseBasicParsing = $true; TimeoutSec = 15 }
    if ($null -ne $Body) {
        $parameters.ContentType = 'application/json'
        $parameters.Body = ConvertTo-Json -InputObject $Body -Depth 12 -Compress
    }
    try { $reply = Invoke-WebRequest @parameters }
    catch {
        if ($_.Exception.Response -and [int]$_.Exception.Response.StatusCode -eq $Expected) { return }
        throw "$Method $Path failed. Expected HTTP $Expected. $($_.Exception.Message)"
    }
    if ([int]$reply.StatusCode -ne $Expected) { throw "$Method $Path expected $Expected, received $($reply.StatusCode)." }
    if ($reply.Content) { ConvertFrom-Json -InputObject $reply.Content }
}

function Get-DemoToken([string]$Account) {
    if (!$env:FLOWFORGE_DEMO_PASSWORD) { throw 'Set FLOWFORGE_DEMO_PASSWORD.' }
    (Invoke-DemoApi POST /auth/login '' @{email="$Account@example.invalid";password=$env:FLOWFORGE_DEMO_PASSWORD}).accessToken
}

function Assert-Demo($Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

function Wait-Demo($Condition, [string]$Message) {
    $deadline = [datetime]::UtcNow.AddSeconds(25)
    do {
        $result = & $Condition
        if ($result) { return $result }
        Start-Sleep -Milliseconds 250
    } while ([datetime]::UtcNow -lt $deadline)
    throw $Message
}
