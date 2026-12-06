# Seeds a realistic demo dataset for the P10 report screenshots.
# Prints the recruiter credentials and the application id to open in the UI.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$stamp = Get-Date -Format 'HHmmss'

function Call($method, $url, $token, $body) {
  $headers = @{}
  if ($token) { $headers['Authorization'] = "Bearer $token" }
  $params = @{ Method = $method; Uri = $url; Headers = $headers; ContentType = 'application/json' }
  if ($null -ne $body) { $params['Body'] = ($body | ConvertTo-Json -Depth 14) }
  $response = Invoke-WebRequest @params
  return ($response.Content | ConvertFrom-Json)
}

$email = "sarah.martin-$stamp@live.test"
$password = 'LiveTest!2345'
Call POST "$base/auth/register" $null @{ email = $email; password = $password; fullName = 'Sarah Martin' } | Out-Null
$login = Call POST "$base/auth/login" $null @{ email = $email; password = $password }
$token = $login.accessToken
$me = Call GET "$base/me" $token $null
$orgId = $me.organizations[0].id

$skillJava = Call POST "$base/orgs/$orgId/skills" $token @{ name = "Java" }
$skillAlgo = Call POST "$base/orgs/$orgId/skills" $token @{ name = "Algorithms" }
$skillSpring = Call POST "$base/orgs/$orgId/skills" $token @{ name = "Spring" }

function NewQcm([string]$title, [string]$statement, $skillId) {
  $content = @{
    title = $title; statement = $statement; difficulty = 3
    durationHintSec = 600; points = 10
    skills = @(@{ skillId = $skillId; weight = 1 })
    qcm = @{
      mode = 'SINGLE'
      options = @(@{ text = 'An inversion-of-control bean container' }, @{ text = 'A relational database engine' }, @{ text = 'A message broker' })
      correctOptions = @(0)
      explanation = 'The IoC container manages bean lifecycles.'
    }
  }
  $q = Call POST "$base/orgs/$orgId/questions" $token @{ type = 'QCM'; content = $content }
  Call POST "$base/orgs/$orgId/questions/$($q.id)/publish" $token $null | Out-Null
  return $q.id
}

$qcm1 = NewQcm "Spring core container" 'What is the Spring ApplicationContext primarily?' $skillJava.id
$qcm2 = NewQcm "Collection complexity" 'Which structure backs an O(1) average lookup?' $skillAlgo.id
$qrocContent = @{
  title = 'Dependency management concept'; statement = 'Name the core Spring concept that supplies collaborators to a bean.'; difficulty = 2
  durationHintSec = 600; points = 10
  skills = @(@{ skillId = $skillSpring.id; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qroc = Call POST "$base/orgs/$orgId/questions" $token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$orgId/questions/$($qroc.id)/publish" $token $null | Out-Null

$job = Call POST "$base/orgs/$orgId/jobs" $token @{ title = 'Backend Engineer'; description = $null; seniorityLevel = 'SENIOR'; location = 'Paris'; stack = @('Java', 'Spring'); salaryRange = $null }
$pipe = Call POST "$base/orgs/$orgId/jobs/$($job.id)/pipelines" $token @{ name = 'Backend hiring pipeline'; templateId = $null }
$pipeUrl = "$base/orgs/$orgId/jobs/$($job.id)/pipelines/$($pipe.id)"
$steps = @(
  @{ type = 'QCM'; title = 'Knowledge check'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcm1 }, @{ questionId = $qcm2 }) } },
  @{ type = 'QROC'; title = 'Short answers'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qroc.id }) } }
)
Call PUT "$pipeUrl/draft" $token @{ name = $null; steps = $steps } | Out-Null
Call POST "$pipeUrl/versions/1/activate" $token $null | Out-Null

$app = Call POST "$base/orgs/$orgId/jobs/$($job.id)/applications" $token @{ email = "john.doe-$stamp@example.com"; fullName = 'John Doe'; phone = $null }
$inv = Call POST "$base/orgs/$orgId/applications/$($app.id)/invitations" $token @{ expiresInDays = 7 }
$candToken = $inv.invitationUrl.Split('/')[-1]

Call POST "$base/candidate/invitations/$candToken/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$candToken/start" $null $null | Out-Null
$step1 = Call POST "$base/candidate/sessions/$candToken/steps/1/start" $null $null
$questions = $step1.currentStep.questions
$q1 = $questions[0]; $q2 = $questions[1]
Call PUT "$base/candidate/sessions/$candToken/steps/1/answers/$($q1.questionId)" $null @{ payload = @{ selectedOptionIds = @($q1.qcm.options[0].id) } } | Out-Null
Call PUT "$base/candidate/sessions/$candToken/steps/1/answers/$($q2.questionId)" $null @{ payload = @{ selectedOptionIds = @($q2.qcm.options[1].id) } } | Out-Null
Call POST "$base/candidate/sessions/$candToken/steps/1/submit" $null $null | Out-Null
$step2 = Call POST "$base/candidate/sessions/$candToken/steps/2/start" $null $null
$qrocQ = $step2.currentStep.questions[0]
Call PUT "$base/candidate/sessions/$candToken/steps/2/answers/$($qrocQ.questionId)" $null @{ payload = @{ text = 'Dependency injection' } } | Out-Null
Call POST "$base/candidate/sessions/$candToken/steps/2/submit" $null $null | Out-Null
Call POST "$base/candidate/sessions/$candToken/complete" $null $null | Out-Null

$appUrl = "$base/orgs/$orgId/applications/$($app.id)"
Call POST "$appUrl/score" $token @{} | Out-Null
Call POST "$appUrl/notes" $token @{ body = 'Strong backend fundamentals. Needs deeper system-design review.' } | Out-Null
Call POST "$appUrl/decision" $token @{ decision = 'MAYBE'; reason = 'Schedule a system design round before final decision.'; expectedCurrent = 'NONE' } | Out-Null

Write-Output "EMAIL=$email"
Write-Output "PASSWORD=$password"
Write-Output "ORG_ID=$orgId"
Write-Output "JOB_ID=$($job.id)"
Write-Output "APPLICATION_ID=$($app.id)"
