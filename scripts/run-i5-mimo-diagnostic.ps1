param(
    [ValidateRange(0.001, 0.20)]
    [decimal]$MaxBudgetUsd = 0.20,
    [switch]$AuthorizeDiagnosticSample,
    [switch]$EvaluationOnly
)

$ErrorActionPreference = 'Stop'
if (-not $AuthorizeDiagnosticSample) {
    throw 'MiMo I5 diagnostic sample is disabled. Re-run with -AuthorizeDiagnosticSample after approving the independent sample budget.'
}
if ([string]::IsNullOrWhiteSpace($env:MIMO_API_KEY)) {
    $env:MIMO_API_KEY = [Environment]::GetEnvironmentVariable('MIMO_API_KEY', 'User')
}
if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable('MIMO_API_KEY'))) {
    throw 'Missing environment variable MIMO_API_KEY. Credentials are never accepted on the command line.'
}

$previousBudget = $env:I5_MIMO_DIAGNOSTIC_MAX_BUDGET_USD
try {
    $env:I5_MIMO_DIAGNOSTIC_MAX_BUDGET_USD = $MaxBudgetUsd.ToString([System.Globalization.CultureInfo]::InvariantCulture)
    $mode = if ($EvaluationOnly) { 'evaluation-only' } else { 'full-turn' }
    Write-Host "Starting isolated MiMo I5 diagnostic sample: mode=$mode cases=19 budgetUsd=$MaxBudgetUsd"
    $mavenArgs = @('-q', '-Preal-mimo-diagnostic', '-Dtest=MimoDiagnosticSampleEvalIT')
    if ($EvaluationOnly) { $mavenArgs += '-Di5.mimo.diagnostic.evaluation-only=true' }
    & mvn @mavenArgs test
    if ($LASTEXITCODE -ne 0) { throw "MiMo diagnostic sample failed with Maven exit code $LASTEXITCODE." }
} finally {
    if ($null -eq $previousBudget) { Remove-Item Env:I5_MIMO_DIAGNOSTIC_MAX_BUDGET_USD -ErrorAction SilentlyContinue }
    else { $env:I5_MIMO_DIAGNOSTIC_MAX_BUDGET_USD = $previousBudget }
}
