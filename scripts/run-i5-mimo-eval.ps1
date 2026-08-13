param(
    # 10 CNY is treated as a conservative 1 USD ceiling for this isolated MiMo run.
    [ValidateRange(0.001, 1.00)]
    [decimal]$MaxBudgetUsd = 1.00,
    [switch]$AuthorizeFormal75Runs
)

$ErrorActionPreference = 'Stop'

if (-not $AuthorizeFormal75Runs) {
    throw 'MiMo I5 v2 formal 25x3 evaluation is disabled. Re-run with -AuthorizeFormal75Runs after approving the independent MiMo budget.'
}

if ([string]::IsNullOrWhiteSpace($env:MIMO_API_KEY)) {
    $env:MIMO_API_KEY = [Environment]::GetEnvironmentVariable('MIMO_API_KEY', 'User')
}
if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable('MIMO_API_KEY'))) {
    throw 'Missing environment variable MIMO_API_KEY. Credentials are never accepted on the command line.'
}

$datasetPath = Join-Path $PSScriptRoot '..\eval\single-turn\cases.v2.json'
$dataset = Get-Content -LiteralPath $datasetPath -Raw -Encoding utf8 | ConvertFrom-Json
if ($dataset.datasetVersion -ne '2.0' -or $dataset.datasetStatus -ne 'FROZEN') {
    throw 'I5 v2 MiMo evaluation is disabled: cases.v2.json is not frozen.'
}
if ($dataset.cases.Count -ne 25) {
    throw "I5 v2 MiMo evaluation is disabled: expected 25 frozen cases, found $($dataset.cases.Count)."
}

# Process-scoped only: no credential or budget value is persisted to user/machine settings.
$previousBudget = $env:I5_MIMO_MAX_BUDGET_USD
try {
    $env:I5_MIMO_MAX_BUDGET_USD = $MaxBudgetUsd.ToString(
        [System.Globalization.CultureInfo]::InvariantCulture)
    Write-Host "Starting I5 v2 formal evaluation: provider=MIMO model=mimo-v2.5 runs=75 budgetUsd=$MaxBudgetUsd"
    & mvn -q -Preal-mimo-eval '-Dtest=MimoSingleTurnEvalIT' test
    if ($LASTEXITCODE -ne 0) {
        throw "MiMo I5 v2 evaluation failed with Maven exit code $LASTEXITCODE. Inspect the newly created eval/reports/v2/i5-mimo-* report."
    }
} finally {
    if ($null -eq $previousBudget) {
        Remove-Item Env:I5_MIMO_MAX_BUDGET_USD -ErrorAction SilentlyContinue
    } else {
        $env:I5_MIMO_MAX_BUDGET_USD = $previousBudget
    }
}
