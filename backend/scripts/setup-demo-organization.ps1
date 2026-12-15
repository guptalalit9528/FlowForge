# Explicit, local-only provisioning. No passwords in command arguments or output.
[CmdletBinding()]
param(
    [switch]$EnableDemo,
    [ValidateRange(1,65535)][int]$Port=8080,
    [string]$EnvFile="$env:LOCALAPPDATA\FlowForge\demo.env"
)
$ErrorActionPreference='Stop'
if (!$EnableDemo) { throw 'Opt in with -EnableDemo only on an isolated local demo.' }
$BaseUrl="http://127.0.0.1:$Port"
. "$PSScriptRoot\DemoHttp.ps1"
$policy=Invoke-DemoApi GET /auth/policy
Assert-Demo ($policy.capture -eq $true) 'Requires the demo profile and Mailpit capture.'
$cfg=@{}
foreach ($line in (Get-Content -LiteralPath $EnvFile)) {
    if ($line -match '^(FLOWFORGE_(BOOTSTRAP_ADMIN_EMAIL|BOOTSTRAP_ADMIN_PASSWORD|DEMO_PASSWORD))=(.+)$') {
        $cfg[$Matches[1]]=$Matches[3].Trim().Trim('"').Trim("'")
    }
}
Assert-Demo ($cfg.Count -eq 3 -and $cfg.FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL -like '*@example.invalid') 'Expected the local synthetic operator and demo secrets.'
$token=(Invoke-DemoApi POST /auth/login '' @{email=$cfg.FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL;password=$cfg.FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD}).accessToken
function Get-FixtureUser([string]$address) {
    $query=[uri]::EscapeDataString($address)
    $result=Invoke-DemoApi GET "/admin/users?q=$query" $token
    if ($result.totalElements -gt 0) {
        Assert-Demo ($result.totalElements -eq 1 -and $result.users[0].email -eq $address) "Ambiguous fixture $address."
        return $result.users[0]
    }
}
function Test-FixtureUser($user,$entry) {
    Assert-Demo ($user.enabled -and $user.status -eq 'ACTIVE' -and $user.department.id -eq $entry.department.id -and
        !(Compare-Object @($user.roles) @($entry.roles))) "Unexpected state for $($entry.email). Review manually. Existing accounts are never edited."
}
try {
    $before=Invoke-DemoApi GET /admin/readiness $token
    $departments=Invoke-DemoApi GET /departments/options $token
    $plan=@()
    foreach ($n in 1..10) {
        $suffix='{0:000}' -f $n
        $dept=@($departments | Where-Object code -eq "DEPT-$suffix")
        Assert-Demo ($dept.Count -eq 1) "Missing active DEPT-$suffix."
        foreach ($kind in @('requester','manager')) {
            $name="zz-$kind-$suffix"
            if ($kind -eq 'manager' -and $n -le 2) { $name=@('z-it-manager','z-hr-manager')[$n-1] }
            $roles=if ($kind -eq 'manager') { 'APPROVER','MANAGER' } else { 'REQUESTER' }
            $entry=@{department=$dept[0];email="$name@example.invalid";roles=@($roles);displayName="Demo $kind $suffix"}
            $existing=Get-FixtureUser $entry.email
            if ($existing) { Test-FixtureUser $existing $entry }
            else { $plan+=$entry }
        }
    }
    foreach ($entry in $plan) {
        $body=@{displayName=$entry.displayName;email=$entry.email;password=$cfg.FLOWFORGE_DEMO_PASSWORD;roles=@()}
        $newUser=Invoke-DemoApi POST /admin/users $token $body 201
        $null=Invoke-DemoApi PUT "/admin/users/$($newUser.id)/department" $token @{departmentId=$entry.department.id} 204
        # Grant business roles only after membership, only for the account created in this run.
        $null=Invoke-DemoApi PUT "/admin/users/$($newUser.id)/roles" $token @{roles=$entry.roles}
        Test-FixtureUser (Get-FixtureUser $entry.email) $entry
        Write-Output "Created $($entry.email) in $($entry.department.code)"
    }
    $after=Invoke-DemoApi GET /admin/readiness $token
    foreach ($d in $after.departments) {
        if ($d.id -in $departments.id -and ($departments | Where-Object id -eq $d.id).code -match '^DEPT-(00[1-9]|010)$') {
            Assert-Demo ($d.managers -ge 1 -and $d.available -contains 'Department purchase') "Review coverage for $($d.name)"
        }
    }
    Write-Output "Created $($plan.Count). Missing local managers $(@($before.departments | Where-Object { $_.active -and !$_.managers }).Count) -> $(@($after.departments | Where-Object { $_.active -and !$_.managers }).Count). Unassigned $($after.unassigned). Blocked $($after.blocked)."
} finally {
    $null=Invoke-DemoApi POST /auth/logout $token $null 204
    $cfg.Clear()
}
