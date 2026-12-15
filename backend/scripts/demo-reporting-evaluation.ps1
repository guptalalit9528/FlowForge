param([string]$BaseUrl = 'http://127.0.0.1:8080')
$ErrorActionPreference = 'Stop'
if (([uri]$BaseUrl).Host -notin @('localhost','127.0.0.1','[::1]')) { throw 'Use a loopback demo instance.' }
. "$PSScriptRoot/DemoHttp.ps1"

$admin = Get-DemoToken workflow-admin
$auditor = Get-DemoToken auditor
$requester = Get-DemoToken requester
$manager = Get-DemoToken manager
$operator = (Invoke-DemoApi POST /auth/login '' @{
    email=$env:FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL;password=$env:FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD
}).accessToken
$code = "REPORT_DEMO_$([guid]::NewGuid().ToString('N').ToUpperInvariant())"
$workflow = Invoke-DemoApi POST /workflows $admin @{code=$code;name='Synthetic analytics fixture'} -Expected 201
$path = "/workflows/$($workflow.id)"
$draft = Invoke-DemoApi POST "$path/drafts" $admin @{expectedDraftVersion=$workflow.draftVersion;stages=@(
    @{sequence=1;name='Manager';assigneeRole='MANAGER';slaHours=1;when=@{operator='ALWAYS'}}
)}
$version = Invoke-DemoApi POST "$path/publish" $admin @{expectedDraftVersion=$draft.draftVersion}
$body = @{workflowCode=$code;requestType='PURCHASE';payload=@{amount=8000;currency='INR';purpose='Synthetic analytics fixture'}}

$knownLead = @()
foreach ($decision in @('APPROVE','REJECT','RETURN_FOR_CORRECTION')) {
    $case = Invoke-DemoApi POST /requests $requester $body -Expected 201 -Idempotent
    $null = Invoke-DemoApi POST "/tasks/$($case.currentTaskId)/decisions" $manager @{
        decision=$decision;comment='Synthetic analytics outcome'
    } -Idempotent
    if ($decision -ne 'RETURN_FOR_CORRECTION') {
        $state = Invoke-DemoApi GET "/requests/$($case.requestId)/status" $requester
        $history = Invoke-DemoApi GET "/requests/$($case.requestId)/revisions" $requester
        $knownLead += ([datetimeoffset]$state.completedAt - [datetimeoffset]$history[0].submittedAt).TotalSeconds
    }
}
$null = Invoke-DemoApi POST /requests $requester $body -Expected 201 -Idempotent
$null = Invoke-DemoApi POST /requests/drafts $requester $body -Expected 201
$filter = "?workflow=$code"
$summary = Invoke-DemoApi GET "/reports/summary$filter" $auditor
Assert-Demo ($summary.totalSubmitted -eq 4 -and $summary.drafts -eq 1 -and $summary.approved -eq 1 -and
    $summary.rejected -eq 1 -and $summary.returnedForCorrection -eq 1 -and $summary.inProgress -eq 1) 'Unexpected counts.'
Assert-Demo ($summary.completionPercent -eq 50 -and $summary.approvalPercent -eq 50 -and
    $summary.rejectionPercent -eq 50 -and $summary.correctionPercent -eq 25) 'Unexpected rates.'
$durations = Invoke-DemoApi GET "/reports/approval-duration$filter" $auditor
$knownLead = @($knownLead | Sort-Object)
$median = ($knownLead[0] + $knownLead[1]) / 2
$p95 = $knownLead[0] + .95 * ($knownLead[1] - $knownLead[0])
Assert-Demo ($durations.completedWithDuration -eq 2 -and $durations.incompleteCount -eq 2 -and
    [math]::Abs($durations.medianSeconds - $median) -lt .005 -and
    [math]::Abs($durations.p95Seconds - $p95) -lt .005) 'Lead time does not agree with API timestamps.'
$stages = Invoke-DemoApi GET "/reports/stage-performance$filter" $auditor
Assert-Demo ($stages[0].activatedTasks -eq 4 -and $stages[0].completedTasks -eq 3) 'Unexpected Manager metrics.'
$null = Invoke-DemoApi GET "/reports/summary$filter" $operator -Expected 403
$history = Invoke-DemoApi GET /evaluation/historical-baselines $auditor
Assert-Demo ($history.evidenceClass -eq 'HISTORICAL_OBSERVATION' -and
    ($history.datasets | Measure-Object cases -Sum).Sum -eq 32999) 'Historical baseline differs from the source.'
'PASS operational counts, rates, independent REST duration checks, stage metrics, access scope, and historical provenance'

$assumptions = @{
    currency='INR';scenario='MODERATE';evidenceClass='ASSUMPTION';monthlyRequests=1000
    manualActiveMinutes=30;automatedActiveMinutes=10;hourlyEmployeeCost=341
    monthlyOperatingCost=5000;monthlyMaintenanceCost=0;implementationCost=50000;utilizationPercent=100
}
$finance = Invoke-DemoApi POST /evaluation/cost-benefit/calculate $auditor $assumptions
Assert-Demo ($finance.status -eq 'CALCULATED' -and $finance.evidenceClass -eq 'ASSUMPTION' -and
    [decimal]$finance.monthlyHoursRecovered -eq 333.33 -and
    [decimal]$finance.grossMonthlyProductivityValue -eq 113666.67 -and
    [decimal]$finance.netMonthlyProductivityValue -eq 108666.67 -and
    [decimal]$finance.firstYearNetProductivityValue -eq 1254000 -and
    [decimal]$finance.firstYearRoiPercent -eq 1140 -and [decimal]$finance.paybackMonths -eq .46) 'Hypothetical calculation differs.'
$assumptions.Remove('hourlyEmployeeCost')
$incomplete = Invoke-DemoApi POST /evaluation/cost-benefit/calculate $auditor $assumptions
Assert-Demo ($incomplete.status -eq 'INCOMPLETE_INPUTS' -and
    $incomplete.missingInputs -contains 'hourlyEmployeeCost') 'Missing input was not reported.'
'PASS hypothetical cost-benefit calculation and missing input handling'
