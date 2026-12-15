param([string]$BaseUrl = 'http://127.0.0.1:8080', [string]$FixtureJdbcJar)
$ErrorActionPreference = 'Stop'
if (([uri]$BaseUrl).Host -notin @('localhost','127.0.0.1','[::1]')) { throw 'Use a loopback demo instance.' }
. "$PSScriptRoot/DemoHttp.ps1"

$requester = Get-DemoToken requester
$manager = Get-DemoToken manager
$finance = Get-DemoToken finance
$senior = Get-DemoToken senior
$workflowAdmin = Get-DemoToken workflow-admin
$code = "SLA_DEMO_$([guid]::NewGuid().ToString('N').ToUpperInvariant())"
$definition = Invoke-DemoApi POST /workflows $workflowAdmin @{code=$code;name='Synthetic SLA demo'} -Expected 201
$path = "/workflows/$($definition.id)"
$draft = Invoke-DemoApi POST "$path/drafts" $workflowAdmin @{expectedDraftVersion=$definition.draftVersion;stages=@(
    @{sequence=1;name='Manager';assigneeRole='MANAGER';slaHours=1;when=@{operator='ALWAYS'}},
    @{sequence=2;name='Finance';assigneeRole='FINANCE';slaHours=1;when=@{operator='ALWAYS'}}
)}
$null = Invoke-DemoApi POST "$path/publish" $workflowAdmin @{expectedDraftVersion=$draft.draftVersion}
$purchase = Invoke-DemoApi POST /requests $requester @{
    workflowCode=$code;requestType='PURCHASE';payload=@{amount=25000;currency='INR';purpose='Synthetic SLA fixture'}
} -Expected 201 -Idempotent

function Notice($Token, $Purpose, $Link = $purchase.requestId) {
    $inbox = Invoke-DemoApi GET '/notifications?size=100' $Token
    foreach ($item in $inbox) {
        if ($item.purpose -eq $Purpose -and $item.requestId -eq $Link) { return $item }
    }
}

$assigned = Wait-Demo { Notice $manager 'APPROVAL_TASK_ASSIGNED' } 'Manager never received an assignment.'
$null = Invoke-DemoApi GET "/notifications/$($assigned.id)" $requester -Expected 404
$read = Invoke-DemoApi PATCH "/notifications/$($assigned.id)/read" $manager
Assert-Demo ($null -ne $read.readAt) 'Notification was not marked read.'
$managerTask = Invoke-DemoApi GET "/tasks/$($purchase.currentTaskId)" $manager
Assert-Demo (([datetimeoffset]$managerTask.dueAt - [datetimeoffset]$managerTask.activatedAt).TotalHours -eq 1) 'Expected 1-hour due date.'
$null = Wait-Demo { Notice $manager 'APPROVAL_REMINDER_CREATED' } 'The reminder was missing.'
if ($FixtureJdbcJar) {
    $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }
    & $java -cp $FixtureJdbcJar "$PSScriptRoot/SlaDemoFixture.java" $purchase.currentTaskId
    if ($LASTEXITCODE) { throw 'SLA fixture could not be aged.' }
    $null = Wait-Demo { Notice $manager 'APPROVAL_SLA_BREACHED' } 'The breach notice was missing.'
    $null = Wait-Demo { Notice $senior 'APPROVAL_ESCALATED' $null } 'The escalation notice was missing.'
    $stillPending = Invoke-DemoApi GET "/requests/$($purchase.requestId)/status" $requester
    Assert-Demo ($stillPending.status -eq 'PENDING_APPROVAL') 'SLA must preserve pending approval.'
}
$step = Invoke-DemoApi POST "/tasks/$($purchase.currentTaskId)/decisions" $manager @{decision='APPROVE'} -Idempotent
$null = Wait-Demo { Notice $finance 'APPROVAL_TASK_ACTIVATED' } 'Finance never received an activation.'
$null = Invoke-DemoApi POST "/tasks/$($step.nextTaskId)/decisions" $finance @{decision='APPROVE'} -Idempotent
$null = Wait-Demo { Notice $requester 'REQUEST_APPROVED' } 'Requester never received approval.'
if ($FixtureJdbcJar) {
    $timeline = Invoke-DemoApi GET "/requests/$($purchase.requestId)/timeline?size=100" $requester
    foreach ($action in @('APPROVAL_REMINDER_CREATED','APPROVAL_SLA_BREACHED','APPROVAL_ESCALATED')) {
        $matches = @($timeline.events | Where-Object {
            $_.action -eq $action -and $_.metadata.taskId -eq $purchase.currentTaskId
        })
        Assert-Demo ($matches.Count -eq 1) "Expected exactly one manager $action event."
    }
}
'PASS notification lifecycle, ownership, activation due date, and reminder'
if ($FixtureJdbcJar) { 'PASS SLA breach, escalation, deduplication, and financial approval preservation' }
