# ==============================================================================
# AIA - seed a demo dataset against a deployed environment.
#
# Everything is created through the public REST API, so each row goes through the
# same validation, authorisation and audit path a real user would hit. Nothing is
# inserted directly into the database.
#
# Usage:
#   .\seed-demo-azure.ps1
#   .\seed-demo-azure.ps1 -ArchiveUnpublishable     # purge earlier bad drafts
#
# Idempotent: skills are matched by name, questions and jobs by title, so
# re-running fills the gaps instead of duplicating them.
#
# Two invariants worth knowing, both discovered the hard way:
#   * A question version cannot be published without a weighted skill mapping,
#     and the weights must sum to 1. Skills can ONLY be attached at creation
#     time - POST /{id}/versions copies the previous content and accepts no body
#     - so a question created without skills is permanently unpublishable.
#   * Pay periods are YEAR / MONTH / DAY / HOUR, not "MONTHLY".
# ==============================================================================
[CmdletBinding()]
param(
    [string] $ApiBase  = 'https://20.19.210.49.nip.io/api/v1',
    [string] $Email    = 'wael.demo@aia.local',
    [string] $Password = 'WaelDemo!2026',
    # Archive pre-existing questions that have no skill mapping. They can never
    # be published, so leaving them only clutters the bank.
    [switch] $ArchiveUnpublishable
)

$ErrorActionPreference = 'Continue'

function Write-Step { param($m) Write-Host "`n>>> $m" -ForegroundColor Cyan }
function Write-Ok   { param($m) Write-Host "    ok   $m" -ForegroundColor Green }
function Write-Skip { param($m) Write-Host "    --   $m" -ForegroundColor DarkGray }
function Write-Fail { param($m) Write-Host "    FAIL $m" -ForegroundColor Red }

function Invoke-Api {
    param([string] $Method, [string] $Path, [object] $Body, [hashtable] $Headers)
    $a = @{ Uri = "$ApiBase$Path"; Method = $Method; TimeoutSec = 60; UseBasicParsing = $true }
    if ($Headers) { $a.Headers = $Headers }
    if ($null -ne $Body) {
        # PowerShell 5.1 serialises a string body as ISO-8859-1 unless the content
        # type names a charset. Any accented character (this is a French-language
        # product) then reaches the API as a mangled byte and the JSON parser
        # rejects the whole request with 400 MALFORMED_REQUEST. Encoding the body
        # to UTF-8 bytes explicitly is the only reliable fix.
        $json = $Body | ConvertTo-Json -Depth 12 -Compress
        $a.ContentType = 'application/json; charset=utf-8'
        $a.Body = [Text.Encoding]::UTF8.GetBytes($json)
    }
    try {
        $r = Invoke-WebRequest @a
        return @{ ok = $true; status = $r.StatusCode; data = ($r.Content | ConvertFrom-Json) }
    } catch {
        $s = $_.Exception.Response.StatusCode.value__
        $msg = $null
        if ($_.ErrorDetails.Message) {
            try { $msg = ($_.ErrorDetails.Message | ConvertFrom-Json).error.message } catch { $msg = $_.ErrorDetails.Message }
        }
        return @{ ok = $false; status = $s; data = $null; message = $msg }
    }
}

# Normalises the several list envelopes the API uses into a flat array.
function Get-Items {
    param($Response)
    if ($null -eq $Response) { return @() }
    if ($Response -is [array]) { return $Response }
    foreach ($k in @('items', 'content', 'data', 'results')) {
        if ($Response.PSObject.Properties.Name -contains $k) { return @($Response.$k) }
    }
    return @($Response)
}

# ------------------------------------------------------------------------------
# 1. Authenticate once - the auth endpoints are rate limited per IP and per
#    email (5 logins / 15 min), so a second login here could lock the demo out.
# ------------------------------------------------------------------------------
Write-Step "Authenticating against $ApiBase"

$login = Invoke-Api -Method Post -Path '/auth/login' -Body @{ email = $Email; password = $Password }
if (-not $login.ok) {
    if ($login.status -eq 429) {
        Write-Fail 'Rate limited (HTTP 429). Wait a minute, or clear the rl:login* keys in Redis.'
    } else {
        Write-Fail "Login failed (HTTP $($login.status))."
    }
    exit 1
}

$token = $login.data.accessToken
if (-not $token) { $token = $login.data.token }
if (-not $token) { Write-Fail 'No access token in the login response.'; exit 1 }

$auth = @{ Authorization = "Bearer $token" }
Write-Ok "authenticated as $Email"

# The organization always comes from the token, never from the payload.
$me = Invoke-Api -Method Get -Path '/me' -Headers $auth
if (-not $me.ok) { Write-Fail 'Could not read /me'; exit 1 }
$orgId = $me.data.organizations[0].id
Write-Ok "organization: $($me.data.organizations[0].name) ($orgId)"

# ------------------------------------------------------------------------------
# 2. Skills - matched by name so re-runs do not duplicate
# ------------------------------------------------------------------------------
Write-Step 'Skills'

$skillSpecs = @(
    @{ name = 'Java';          category = 'Backend';      description = 'JVM language: collections, concurrency, idioms.' },
    @{ name = 'Spring Boot';   category = 'Backend';      description = 'Dependency injection, REST, transactions, configuration.' },
    @{ name = 'SQL';           category = 'Data';         description = 'Relational modelling, joins, indexing, transactions.' },
    @{ name = 'System Design'; category = 'Architecture'; description = 'Scalability, consistency, failure modes, trade-offs.' },
    @{ name = 'REST APIs';     category = 'Backend';      description = 'Resource modelling, status codes, idempotency.' },
    @{ name = 'Git';           category = 'Tooling';      description = 'Branching, conflict resolution, history hygiene.' }
)

$skillIds = @{}
$existingSkills = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/skills" -Headers $auth).data
foreach ($s in $existingSkills) { $skillIds[$s.name] = $s.id }

foreach ($s in $skillSpecs) {
    if ($skillIds.ContainsKey($s.name)) { Write-Skip "$($s.name) already exists"; continue }
    $res = Invoke-Api -Method Post -Path "/orgs/$orgId/skills" -Body $s -Headers $auth
    if ($res.ok) { $skillIds[$s.name] = $res.data.id; Write-Ok "$($s.name) -> $($res.data.id)" }
    else { Write-Fail "$($s.name) -> HTTP $($res.status) $($res.message)" }
}

# ------------------------------------------------------------------------------
# 3. Optional: archive questions that predate the skill-mapping requirement
# ------------------------------------------------------------------------------
if ($ArchiveUnpublishable) {
    Write-Step 'Archiving unpublishable questions'
    $all = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/questions" -Headers $auth).data
    foreach ($q in $all) {
        if ($q.lifecycle -eq 'ARCHIVED') { continue }
        if (@($q.skills).Count -gt 0) { continue }
        $r = Invoke-Api -Method Post -Path "/orgs/$orgId/questions/$($q.id)/archive" -Headers $auth
        if ($r.ok) { Write-Ok "archived '$($q.title)' ($($q.id))" } else { Write-Fail "archive $($q.id) -> HTTP $($r.status)" }
    }
}

# ------------------------------------------------------------------------------
# 4. Questions - created WITH skill weights, then published
# ------------------------------------------------------------------------------
Write-Step 'Questions'

$existingQuestions = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/questions" -Headers $auth).data |
    Where-Object { $_.lifecycle -ne 'ARCHIVED' }
$existingTitles = @($existingQuestions | ForEach-Object { $_.title })

# Weights across a question must sum to exactly 1.
function Skill-Weights {
    param([object[]] $Pairs)
    return @($Pairs | ForEach-Object { @{ skillId = $skillIds[$_[0]]; weight = $_[1] } })
}

$questionSpecs = @(
    @{
        type      = 'QCM'
        antiCheat = 'MEDIUM'
        tags      = @('java', 'collections')
        skills    = @(@('Java', 0.7), @('System Design', 0.3))
        content   = @{
            title           = 'HashMap vs TreeMap'
            statement       = 'In Java, which statements about `HashMap` and `TreeMap` are correct? Select all that apply.'
            difficulty      = 2
            durationHintSec = 180
            points          = 5
            qcm             = @{
                mode           = 'MULTIPLE'
                options        = @(
                    @{ text = 'HashMap offers O(1) average-time get/put.' },
                    @{ text = 'TreeMap keeps its keys sorted by their natural order.' },
                    @{ text = 'HashMap guarantees iteration order.' },
                    @{ text = 'TreeMap get/put are O(log n).' }
                )
                correctOptions = @(0, 1, 3)
                explanation    = 'HashMap is unordered and average O(1); TreeMap is a red-black tree, ordered and O(log n).'
            }
        }
    },
    @{
        type      = 'QROC'
        antiCheat = 'MEDIUM'
        tags      = @('sql', 'databases')
        skills    = @(@('SQL', 0.7), @('System Design', 0.3))
        content   = @{
            title           = 'Explain a database index'
            statement       = 'Explain, in a few sentences, what a B-tree index does for a relational database and what it costs.'
            difficulty      = 3
            durationHintSec = 600
            points          = 10
            qroc            = @{
                expectedAnswer  = 'A B-tree index keeps keys sorted so lookups, range scans and ordering become logarithmic instead of a full table scan. It costs extra storage and slows inserts, updates and deletes because the index must be maintained.'
                acceptedAnswers = @('B-tree index keeps keys sorted, turning a full scan into a logarithmic lookup.', 'Indexes speed up reads (log n) but cost write performance and storage.')
                caseSensitive   = $false
            }
        }
    },
    @{
        type      = 'CODE'
        antiCheat = 'HIGH'
        tags      = @('java', 'algorithms')
        skills    = @(@('Java', 0.8), @('REST APIs', 0.2))
        content   = @{
            title           = 'Two Sum'
            statement       = 'Given an array of integers and a target, find the indexes of the two numbers that add up to the target. Assume exactly one solution exists. Input: the first line holds n, the second line holds the n integers, the third line holds the target. Output: the two indexes in ascending order, separated by a space.'
            difficulty      = 2
            durationHintSec = 900
            points          = 20
            codeTasks       = @(
                @{
                    language      = 'JAVA'
                    # Program I/O: the runner compiles Main.java and runs `java Main`
                    # once per test case, so the starter must be a complete program.
                    starterCode   = "import java.util.*;`n`npublic class Main {`n    public static void main(String[] args) {`n        Scanner in = new Scanner(System.in);`n        int n = in.nextInt();`n        int[] nums = new int[n];`n        for (int i = 0; i < n; i++) {`n            nums[i] = in.nextInt();`n        }`n        int target = in.nextInt();`n`n        // TODO: find the indexes of the two numbers that add up to target.`n        // Print the two indexes in ascending order, separated by a space.`n        System.out.println(`"0 0`");`n    }`n}"
                    # Bundle key is relative to the aia-code bucket. Upload
                    # infrastructure/fixtures/two-sum-java-v2.json there (see fixtures README).
                    testBundleRef = 'question-tests/two-sum-java-v2.json'
                    timeLimitSec  = 10
                    memoryLimitMb = 256
                    hiddenTests   = $true
                }
            )
        }
    }
)

foreach ($spec in $questionSpecs) {
    $title = $spec.content.title
    if ($existingTitles -contains $title) { Write-Skip "'$title' already in the bank"; continue }

    $content = $spec.content
    $content.skills = Skill-Weights $spec.skills

    $res = Invoke-Api -Method Post -Path "/orgs/$orgId/questions" -Headers $auth -Body @{
        type           = $spec.type
        antiCheatLevel = $spec.antiCheat
        tags           = $spec.tags
        content        = $content
    }
    if (-not $res.ok) { Write-Fail "'$title' creation -> HTTP $($res.status) $($res.message)"; continue }
    Write-Ok "$($spec.type) '$title' created ($($res.data.id))"

    $pub = Invoke-Api -Method Post -Path "/orgs/$orgId/questions/$($res.data.id)/publish" -Headers $auth
    if ($pub.ok) { Write-Ok '  published' }
    else { Write-Fail "  publish -> HTTP $($pub.status) $($pub.message)" }
}

# ------------------------------------------------------------------------------
# 5. Jobs - created then immediately opened
#    A DRAFT job cannot carry a pipeline or invite candidates, so it would be
#    invisible in the workspace.
# ------------------------------------------------------------------------------
Write-Step 'Jobs'

$existingJobs = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/jobs" -Headers $auth).data

$jobSpecs = @(
    @{
        title          = 'Backend Engineer (Java)'
        description    = "We are hiring a backend engineer to work on our assessment platform: REST APIs, Spring Boot, MySQL and asynchronous workloads.`n`nYou will own features end to end, from schema to endpoint to production behaviour."
        seniorityLevel = 'MID'
        location       = 'Tunis, Tunisia'
        stack          = @('Java', 'Spring Boot', 'MySQL', 'RabbitMQ')
        salaryRange    = @{ min = 3200; max = 4500; currency = 'EUR'; period = 'MONTH' }
    },
    @{
        title          = 'Full-Stack Engineer (Angular / Java)'
        description    = "Join the product team building the recruiter and candidate portals. Angular on the front, Spring Boot behind, with a strong emphasis on accessibility and measurable UX."
        seniorityLevel = 'SENIOR'
        location       = 'Remote - EU'
        stack          = @('Angular', 'TypeScript', 'Java', 'PostgreSQL')
        salaryRange    = @{ min = 4500; max = 6200; currency = 'EUR'; period = 'MONTH' }
    }
)

foreach ($j in $jobSpecs) {
    $existing = $existingJobs | Where-Object { $_.title -eq $j.title } | Select-Object -First 1
    if ($existing) {
        if ($existing.status -eq 'DRAFT') {
            $r = Invoke-Api -Method Post -Path "/orgs/$orgId/jobs/$($existing.id)/status" -Headers $auth -Body @{ status = 'OPEN' }
            if ($r.ok) { Write-Ok "$($j.title) existed as draft - opened" } else { Write-Fail "$($j.title) -> HTTP $($r.status)" }
        } else {
            Write-Skip "$($j.title) already $($existing.status)"
        }
        continue
    }

    $res = Invoke-Api -Method Post -Path "/orgs/$orgId/jobs" -Body $j -Headers $auth
    if (-not $res.ok) { Write-Fail "$($j.title) -> HTTP $($res.status) $($res.message)"; continue }
    Write-Ok "$($j.title) created ($($res.data.id))"

    $open = Invoke-Api -Method Post -Path "/orgs/$orgId/jobs/$($res.data.id)/status" -Headers $auth -Body @{ status = 'OPEN' }
    if ($open.ok) { Write-Ok '  opened' } else { Write-Fail "  open -> HTTP $($open.status)" }
}

# ------------------------------------------------------------------------------
# 6. Pipelines
#    A job with no pipeline shows an empty builder, which documents nothing. Each
#    open job gets a realistic ordered pipeline that is then ACTIVATED: activation
#    validates the draft, publishes it immutably and moves the active pointer, and
#    it is what the recruiter UI needs for the steps to render as a real flow
#    rather than a blank form.
#
#    The draft is saved with PUT (full replacement of the step list), then
#    POST .../versions/1/activate publishes version 1.
# ------------------------------------------------------------------------------
Write-Step 'Pipelines'

# A question is PUBLISHED once its lifecycle is ACTIVE (not "PUBLISHED" - the
# enum value is ACTIVE). Only published questions can be pinned into a pipeline.
$qByTitle = @{}
foreach ($q in (Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/questions" -Headers $auth).data)) {
    if ($q.lifecycle -eq 'ACTIVE' -and $q.currentVersionNo) { $qByTitle[$q.title] = $q.id }
}

function Question-Selection {
    param([string] $Title)
    if (-not $qByTitle.ContainsKey($Title)) { return $null }
    return @{
        mode      = 'FIXED'
        questions = @(@{ questionId = $qByTitle[$Title] })
    }
}

$pipelineSpecs = @{
    'Backend Engineer (Java)' = @{
        name  = 'Backend Engineer — pipeline standard'
        steps = @(
            @{ type = 'SCREENING';   title = 'Présélection du CV et des prérequis'; durationSec = 900 },
            @{ type = 'QCM';         title = 'QCM Java et collections';             durationSec = 900;  question = 'HashMap vs TreeMap' },
            @{ type = 'QROC';        title = 'Question ouverte sur les index SQL';  durationSec = 1200; question = 'Explain a database index' },
            @{ type = 'CODE';        title = 'Exercice de code : Two Sum';          durationSec = 1800; question = 'Two Sum' },
            @{ type = 'LIVE_CODING'; title = 'Entretien technique en direct';       durationSec = 3600 },
            @{ type = 'CULTURE_FIT'; title = 'Rencontre avec l''équipe';            durationSec = 1800 }
        )
    }
    'Full-Stack Engineer (Angular / Java)' = @{
        name  = 'Full-Stack Engineer — pipeline standard'
        steps = @(
            @{ type = 'SCREENING';     title = 'Présélection du CV et des prérequis'; durationSec = 900 },
            @{ type = 'QCM';           title = 'QCM Java et collections';             durationSec = 900;  question = 'HashMap vs TreeMap' },
            @{ type = 'CODE';          title = 'Exercice de code : Two Sum';          durationSec = 1800; question = 'Two Sum' },
            @{ type = 'SYSTEM_DESIGN'; title = 'Conception d''une architecture web';  durationSec = 2700 },
            @{ type = 'LIVE_CODING';   title = 'Entretien technique en direct';       durationSec = 3600 },
            @{ type = 'CULTURE_FIT';   title = 'Rencontre avec l''équipe';            durationSec = 1800 }
        )
    }
}

foreach ($title in $pipelineSpecs.Keys) {
    $job = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/jobs" -Headers $auth).data |
        Where-Object { $_.title -eq $title } | Select-Object -First 1
    if (-not $job) { Write-Fail "job '$title' not found - cannot add a pipeline"; continue }

    $spec    = $pipelineSpecs[$title]
    $pipereq = "/orgs/$orgId/jobs/$($job.id)/pipelines"
    $listed  = Get-Items (Invoke-Api -Method Get -Path $pipereq -Headers $auth).data
    $pipeline = $listed | Select-Object -First 1

    # 1. Create the pipeline (empty draft version 1) if the job has none.
    if (-not $pipeline) {
        $created = Invoke-Api -Method Post -Path $pipereq -Headers $auth -Body @{ name = $spec.name }
        if (-not $created.ok) { Write-Fail "'$title' pipeline -> HTTP $($created.status) $($created.message)"; continue }
        $pipeline = $created.data
        Write-Ok "$title : pipeline created ($($pipeline.id))"
    }

    # An already-correct pipeline must not be versioned again on every run, so
    # compare what is live against what we want before touching anything.
    $wantedTitles = @($spec.steps | ForEach-Object { $_.title })
    $wantBindings = @($spec.steps | Where-Object { $_.question }).Count
    $liveSteps    = @($pipeline.active.steps)
    $liveTitles   = @($liveSteps | ForEach-Object { $_.title })
    $liveBindings = @($liveSteps | Where-Object { $_.questionSelection }).Count

    $sameTitles   = ($liveTitles.Count -eq $wantedTitles.Count) -and
                    (($liveTitles -join '|') -eq ($wantedTitles -join '|'))
    if ($sameTitles -and $liveBindings -ge $wantBindings) {
        Write-Skip "$title : active version $($pipeline.activeVersionNo) already correct"
        continue
    }

    # 2. Save the ordered step list into the draft (replace-all semantics).
    $steps = @()
    foreach ($s in $spec.steps) {
        $step = @{ type = $s.type; title = $s.title; durationSec = $s.durationSec }
        if ($s.question) {
            $sel = Question-Selection -Title $s.question
            if ($sel) { $step.questionSelection = $sel }
            else { Write-Fail "  question '$($s.question)' is not published - step left unbound" }
        }
        $steps += $step
    }

    $saved = Invoke-Api -Method Put -Path "$pipereq/$($pipeline.id)/draft" -Headers $auth -Body @{ name = $spec.name; steps = $steps }
    if (-not $saved.ok) { Write-Fail "  save draft -> HTTP $($saved.status) $($saved.message)"; continue }
    Write-Ok "  $($steps.Count) steps saved to the draft"

    # 3. Activate: validates, publishes immutably, moves the active pointer. A
    #    pipeline that is already published needs the NEXT version number, and
    #    versions are never editable once published.
    #    (No `??` here: null-coalescing is PowerShell 7+, this must run on 5.1.)
    $activeNo = if ($null -ne $pipeline.activeVersionNo) { [int] $pipeline.activeVersionNo } else { 0 }
    $nextVersion = $activeNo + 1
    $activated = Invoke-Api -Method Post -Path "$pipereq/$($pipeline.id)/versions/$nextVersion/activate" -Headers $auth
    if ($activated.ok) { Write-Ok "  version $nextVersion activated" }
    else { Write-Fail "  activate v$nextVersion -> HTTP $($activated.status) $($activated.message)" }
}

# ------------------------------------------------------------------------------
# 7. Candidates
#    There is no standalone "create candidate" endpoint: a candidate is created
#    as a side effect of applying to a job. An unknown email creates the global
#    candidate record, a known one reuses it and only adds an application.
#    Skipped when applications already exist so re-runs stay cheap (each call
#    is a write against the public, rate-limited surface).
# ------------------------------------------------------------------------------
Write-Step 'Candidates'

$jobs = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/jobs" -Headers $auth).data |
    Where-Object { $_.status -eq 'OPEN' }

if (@($jobs).Count -eq 0) {
    Write-Skip 'no open job to apply to'
} else {
    $applicants = @(
        @{ fullName = 'Amine Belhaj';     email = 'amine.belhaj@example.com';   phone = '+216 20 111 222' },
        @{ fullName = 'Sarra Trabelsi';   email = 'sarra.trabelsi@example.com'; phone = '+216 20 222 333' },
        @{ fullName = 'Youssef Khelifi';  email = 'youssef.khelifi@example.com'; phone = '+216 20 333 444' },
        @{ fullName = 'Nour Ben Salah';   email = 'nour.bensalah@example.com';  phone = '+216 20 444 555' },
        @{ fullName = 'Mehdi Gharbi';     email = 'mehdi.gharbi@example.com';   phone = '+216 20 555 666' },
        @{ fullName = 'Ines Bouazizi';    email = 'ines.bouazizi@example.com';  phone = '+216 20 666 777' },
        @{ fullName = 'Karim Jlassi';     email = 'karim.jlassi@example.com';   phone = '+216 20 777 888' },
        @{ fullName = 'Rania Hamdi';      email = 'rania.hamdi@example.com';    phone = '+216 20 888 999' }
    )

    # Spread the applicants across the open jobs, round-robin.
    $i = 0
    foreach ($a in $applicants) {
        $job = $jobs[$i % @($jobs).Count]
        $i++

        $res = Invoke-Api -Method Post -Path "/orgs/$orgId/jobs/$($job.id)/applications" -Body $a -Headers $auth
        if ($res.ok) { Write-Ok "$($a.fullName) applied to '$($job.title)'" }
        elseif ($res.status -eq 409) { Write-Skip "$($a.email) already applied to '$($job.title)'" }
        else { Write-Fail "$($a.email) -> HTTP $($res.status) $($res.message)" }
    }
}

# ------------------------------------------------------------------------------
# 7. Summary
# ------------------------------------------------------------------------------
Write-Step 'Final state'

foreach ($what in @('skills', 'questions', 'jobs', 'candidates')) {
    $items = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/$what" -Headers $auth).data
    $active = @($items | Where-Object { $_.lifecycle -ne 'ARCHIVED' })
    Write-Ok ("{0,-12} {1,3} active   ({2} total)" -f $what, $active.Count, @($items).Count)
}
