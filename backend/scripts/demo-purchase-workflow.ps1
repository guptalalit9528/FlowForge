param([uri]$BaseUrl = 'http://127.0.0.1:8080')

$ErrorActionPreference = 'Stop'
if ($BaseUrl.Host -notin @('127.0.0.1', 'localhost', '[::1]') -or
    $BaseUrl.AbsolutePath -ne '/' -or $BaseUrl.Scheme -notin @('http', 'https')) {
    throw 'Point the demo at the root URL of a local FlowForge demo instance.'
}
foreach ($name in @('FLOWFORGE_DEMO_PASSWORD', 'FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL', 'FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD')) {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name))) {
        throw "Set $name in the environment before running the demo."
    }
}

Add-Type -AssemblyName System.Net.Http
$client = [Net.Http.HttpClient]::new()
$client.Timeout = [TimeSpan]::FromSeconds(20)
$root = $BaseUrl.AbsoluteUri.TrimEnd('/')

function New-Key { [guid]::NewGuid().ToString('N') }

function Assert-Equal($Actual, $Expected, [string]$Message) {
    if ($Actual -cne $Expected) { throw "$Message (expected '$Expected', received '$Actual')." }
}

function Send-Api([string]$Method, [string]$Path, [string]$Token, $Body, [string]$Key) {
    $message = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::new($Method), "$root/api/v1$Path")
    if ($Token) { $message.Headers.Authorization = [Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer', $Token) }
    if ($Key) { $message.Headers.Add('Idempotency-Key', $Key) }
    if ($null -ne $Body) {
        $encoded = ConvertTo-Json -InputObject $Body -Depth 12 -Compress
        $message.Content = [Net.Http.StringContent]::new($encoded, [Text.Encoding]::UTF8, 'application/json')
    }
    [pscustomobject]@{ Request = $message; Pending = $client.SendAsync($message) }
}

function Read-Api($Exchange) {
    try {
        $response = $Exchange.Pending.GetAwaiter().GetResult()
        try {
            $content = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            $body = if ($content) { ConvertFrom-Json -InputObject $content }
            [pscustomobject]@{ Status = [int]$response.StatusCode; Body = $body }
        } finally { $response.Dispose() }
    } finally { $Exchange.Request.Dispose() }
}

function Invoke-Api([string]$Method, [string]$Path, [string]$Token, $Body = $null,
                    [string]$Key = '', [int]$Expected = 200) {
    $exchange = Send-Api $Method $Path $Token $Body $Key
    $reply = Read-Api $exchange
    Assert-Equal $reply.Status $Expected "$Method $Path returned $($reply.Body.code)"
    $reply.Body
}

function Get-Token([string]$Email, [string]$Password) {
    (Invoke-Api POST /auth/login '' @{ email = $Email; password = $Password }).accessToken
}

function New-Payload([decimal]$Amount) {
    @{ amount = $Amount; currency = 'INR'; purpose = 'Synthetic purchase approval demonstration' }
}

function New-Submission([decimal]$Amount) {
    @{ workflowCode = $workflowCode; requestType = 'PURCHASE'; payload = (New-Payload $Amount) }
}

function Start-Purchase([decimal]$Amount, [string]$Token = $requester) {
    Invoke-Api POST /requests $Token (New-Submission $Amount) (New-Key) 201
}

function Get-History([string]$Id, [string]$Token = $requester) {
    Invoke-Api GET "/requests/$Id/timeline" $Token
}

function Decide([string]$Task, [string]$Token, [string]$Action, [int]$Expected = 200, [string]$Key = (New-Key)) {
    $body = @{ decision = $Action; comment = 'Synthetic demonstration decision' }
    Invoke-Api POST "/tasks/$Task/decisions" $Token $body $Key $Expected
}

function Publish-Policy([int]$ExpectedVersion, [int]$Finance, [int]$Senior) {
    $stages = @(
        @{ sequence = 1; name = 'Manager review'; assigneeRole = 'MANAGER'; slaHours = 48
           when = @{ operator = 'ALWAYS' } },
        @{ sequence = 2; name = 'Finance review'; assigneeRole = 'FINANCE'; slaHours = 72
           when = @{ field = 'amount'; operator = 'GTE'; value = $Finance } },
        @{ sequence = 3; name = 'Senior review'; assigneeRole = 'SENIOR_MANAGEMENT'; slaHours = 72
           when = @{ field = 'amount'; operator = 'GT'; value = $Senior } }
    )
    $draft = Invoke-Api POST "$workflow/drafts" $administrator @{ expectedDraftVersion = $ExpectedVersion; stages = $stages }
    $expected = @{ expectedDraftVersion = $draft.draftVersion }
    $null = Invoke-Api POST "$workflow/validate" $administrator $expected
    Invoke-Api POST "$workflow/publish" $administrator $expected
}

try {
    $ready = Invoke-RestMethod "$root/actuator/health/readiness"
    Assert-Equal $ready.status UP 'Packaged service readiness'
    $password = $env:FLOWFORGE_DEMO_PASSWORD
    $requester = Get-Token 'requester@example.invalid' $password
    $manager = Get-Token 'manager@example.invalid' $password
    $finance = Get-Token 'finance@example.invalid' $password
    $senior = Get-Token 'senior@example.invalid' $password
    $administrator = Get-Token 'workflow-admin@example.invalid' $password
    $auditor = Get-Token 'auditor@example.invalid' $password
    $operator = Get-Token $env:FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL $env:FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD

    $suffix = New-Key
    $workflowCode = "PURCHASE_DEMO_$($suffix.ToUpperInvariant())"
    $definition = Invoke-Api POST /workflows $administrator @{ code = $workflowCode; name = 'Synthetic purchase API demo' } '' 201
    $workflow = "/workflows/$($definition.id)"
    $version1 = Publish-Policy $definition.draftVersion 10000 50000

    $draft = Invoke-Api POST /requests/drafts $requester (New-Submission 7999) '' 201
    $singlePath = "/requests/$($draft.requestId)"
    $edited = Invoke-Api PATCH $singlePath $requester @{ expectedVersion = $draft.version; payload = (New-Payload 8000) }
    $single = Invoke-Api POST "$singlePath/submissions" $requester @{ expectedVersion = $edited.version } (New-Key)
    $tasks = (Get-History $single.requestId).tasks
    Assert-Equal ($tasks.role -join ',') MANAGER 'INR 8000 route'
    Assert-Equal (Decide $single.currentTaskId $manager APPROVE).status APPROVED 'Single-level result'
    Write-Output 'PASS 1  Single-level approval'

    $two = Start-Purchase 25000
    $tasks = (Get-History $two.requestId).tasks
    Assert-Equal ($tasks.role -join ',') 'MANAGER,FINANCE' 'INR 25000 route'
    $null = Decide $tasks[1].taskId $finance APPROVE 409
    $transition = Decide $tasks[0].taskId $manager APPROVE
    Assert-Equal $transition.nextTaskId $tasks[1].taskId 'Manager activates Finance'
    Assert-Equal (Decide $transition.nextTaskId $finance APPROVE).status APPROVED 'Two-level result'
    Write-Output 'PASS 2  Two-level approval and waiting-task rejection'

    $three = Start-Purchase 80000
    $tasks = (Get-History $three.requestId).tasks
    Assert-Equal ($tasks.role -join ',') 'MANAGER,FINANCE,SENIOR_MANAGEMENT' 'INR 80000 route'
    $step = Decide $three.currentTaskId $manager APPROVE
    $step = Decide $step.nextTaskId $finance APPROVE
    $step = Decide $step.nextTaskId $senior APPROVE
    Assert-Equal $step.status APPROVED 'Three-level result'
    $history = Get-History $three.requestId $auditor
    Assert-Equal ($history.tasks.decision.decision -join ',') 'APPROVE,APPROVE,APPROVE' 'Decision history'
    Assert-Equal ($history.events.action -join ',') ('REQUEST_SUBMITTED,APPROVAL_TASK_ACTIVATED,TASK_APPROVED,' +
        'APPROVAL_TASK_ACTIVATED,TASK_APPROVED,APPROVAL_TASK_ACTIVATED,TASK_APPROVED,REQUEST_APPROVED') 'Audit history'
    Write-Output 'PASS 3  Three-level approval, decisions, and audit'

    $rejected = Start-Purchase 80000
    $step = Decide $rejected.currentTaskId $manager APPROVE
    Assert-Equal (Decide $step.nextTaskId $finance REJECT).status REJECTED 'Rejection result'
    $tasks = (Get-History $rejected.requestId).tasks
    Assert-Equal $tasks[0].decision.decision APPROVE 'Earlier decision survives rejection'
    Assert-Equal $tasks[2].status SKIPPED 'Senior task closed on rejection'
    $null = Decide $tasks[2].taskId $senior APPROVE 409
    Write-Output 'PASS 4  Rejection preserves prior decisions and stops routing'

    $original = Start-Purchase 80000
    $oldFinance = (Decide $original.currentTaskId $manager APPROVE).nextTaskId
    Assert-Equal (Decide $oldFinance $finance RETURN_FOR_CORRECTION).status RETURNED_FOR_CORRECTION 'Return result'
    $between = Invoke-Api GET $workflow $administrator
    $version2 = Publish-Policy $between.draftVersion 30000 60000
    $new = Start-Purchase 25000
    $correction = @{ expectedRevision = 1; payload = (New-Payload 25000) }
    $corrected = Invoke-Api POST "/requests/$($original.requestId)/resubmissions" $requester $correction (New-Key)
    Assert-Equal $corrected.workflowVersionId $original.workflowVersionId 'Correction uses the pinned policy'
    Assert-Equal $corrected.currentRevision 2 'Correction creates a second revision'
    $revisions = @(Invoke-Api GET "/requests/$($original.requestId)/revisions" $requester)
    Assert-Equal $revisions[0].payload.amount 80000 'Original purchase retained'
    Assert-Equal ($revisions[0].route.role -join ',') 'MANAGER,FINANCE,SENIOR_MANAGEMENT' 'Original route retained'
    Assert-Equal $revisions[1].payload.amount 25000 'Corrected amount persisted'
    Assert-Equal ($revisions[1].route.role -join ',') 'MANAGER,FINANCE' 'Corrected route uses V1 thresholds'
    $tasks = (Get-History $original.requestId).tasks
    Assert-Equal $tasks[3].role MANAGER 'Correction restarts at the Manager stage'
    Assert-Equal $tasks[3].status OPEN 'Corrected Manager stage is open'
    $null = Decide $oldFinance $finance APPROVE 409
    $step = Decide $corrected.currentTaskId $manager APPROVE
    Assert-Equal (Decide $step.nextTaskId $finance APPROVE).status APPROVED 'Corrected purchase completes'
    Write-Output 'PASS 5  Correction preserves both revisions and restarts approval'

    Assert-Equal $original.workflowVersionId $version1.workflowVersionId 'Original purchase pins V1'
    Assert-Equal $new.workflowVersionId $version2.workflowVersionId 'New purchase pins V2'
    Assert-Equal ((Get-History $new.requestId).tasks.role -join ',') MANAGER 'V2 changes the INR 25000 route'
    $oldPolicy = Invoke-Api GET "$workflow/versions/$($version1.workflowVersionId)" $auditor
    $newPolicy = Invoke-Api GET "$workflow/versions/$($version2.workflowVersionId)" $auditor
    Assert-Equal $oldPolicy.checksum $version1.checksum 'Published V1 checksum retained'
    Assert-Equal $newPolicy.checksum $version2.checksum 'Published V2 checksum retained'
    Write-Output 'PASS 6  Independently preserved published versions'

    $dualEmail = "zz-flowforge-demo-$suffix@example.invalid"
    $null = Invoke-Api POST /admin/users $operator @{
        email = $dualEmail; displayName = 'Synthetic dual-role requester'; password = $password
        roles = @('REQUESTER', 'APPROVER', 'MANAGER')
    } '' 201
    $dual = Get-Token $dualEmail $password
    $null = Invoke-Api GET $singlePath $dual $null '' 404
    $self = Start-Purchase 1 $dual
    $selfTask = (Get-History $self.requestId $dual).tasks[0]
    if ($selfTask.assigneeId -eq $self.requesterId) { throw 'The requester was incorrectly selected to self-approve.' }
    $null = Decide $selfTask.taskId $dual APPROVE 403
    $null = Decide $selfTask.taskId $administrator APPROVE 403

    $submission = New-Submission 8000
    $requestKey = New-Key
    $request1 = Send-Api POST /requests $requester $submission $requestKey
    $request2 = Send-Api POST /requests $requester $submission $requestKey
    $reply1 = Read-Api $request1
    $reply2 = Read-Api $request2
    Assert-Equal $reply1.Status 201 'First concurrent submission'
    Assert-Equal $reply2.Status 201 'Second concurrent submission'
    Assert-Equal $reply1.Body.requestId $reply2.Body.requestId 'Duplicate submission replays the same request'
    $null = Invoke-Api POST /requests $requester (New-Submission 8001) $requestKey 409

    $taskId = $reply1.Body.currentTaskId
    $decisionKey = New-Key
    $competingKey = New-Key
    $decisionPath = "/tasks/$taskId/decisions"
    $comment = 'Synthetic demonstration decision'
    $approval = Send-Api POST $decisionPath $manager @{ decision = 'APPROVE'; comment = $comment } $decisionKey
    $rejection = Send-Api POST $decisionPath $manager @{ decision = 'REJECT'; comment = $comment } $competingKey
    $approveReply = Read-Api $approval
    $rejectReply = Read-Api $rejection
    Assert-Equal ((@($approveReply.Status, $rejectReply.Status) | Sort-Object) -join ',') '200,409' 'One decision wins'
    if ($approveReply.Status -eq 200) {
        $replay = Decide $taskId $manager APPROVE 200 $decisionKey
        Assert-Equal $replay.decisionId $approveReply.Body.decisionId 'Approval replay'
    } else {
        $replay = Decide $taskId $manager REJECT 200 $competingKey
        Assert-Equal $replay.decisionId $rejectReply.Body.decisionId 'Rejection replay'
    }
    $null = Decide $taskId $manager APPROVE 409
    $null = Decide $single.currentTaskId $manager APPROVE 409
    Write-Output 'PASS 7  Authorization, self-approval, retries, and concurrent decisions'
    Write-Output "All seven scenarios passed for $workflowCode."
} finally {
    $client.Dispose()
}
