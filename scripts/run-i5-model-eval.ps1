param(
    [ValidateRange(0.01, 4.99)]
    [decimal]$MaxBudgetCny = 4.99
)

$ErrorActionPreference = 'Stop'

$datasetPath = Join-Path $PSScriptRoot '..\eval\single-turn\cases.v2.json'
$dataset = Get-Content -LiteralPath $datasetPath -Raw -Encoding utf8 | ConvertFrom-Json
if ($dataset.datasetVersion -ne '2.0' -or $dataset.datasetStatus -ne 'FROZEN' `
        -or [string]::IsNullOrWhiteSpace($dataset.goldenSetFrozenAt) `
        -or [string]::IsNullOrWhiteSpace($dataset.freezeApprovedBy)) {
    throw 'I5 v2 paid evaluation is disabled: cases.v2.json is not repository-owner approved and frozen.'
}

foreach ($name in @('DASHSCOPE_API_KEY', 'BAILIAN_API_HOST', 'BAILIAN_WORKSPACE_ID')) {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name))) {
        throw "Missing environment variable $name. I5 does not accept credentials on the command line."
    }
}

$previousBudget = [Environment]::GetEnvironmentVariable('I5_MAX_BUDGET_CNY', 'Process')
try {
    $env:I5_MAX_BUDGET_CNY = $MaxBudgetCny.ToString([Globalization.CultureInfo]::InvariantCulture)
    & mvn -q -P real-model-eval '-Dtest=BailianSingleTurnEvalIT' test
    if ($LASTEXITCODE -ne 0) {
        throw "I5 real-model evaluation failed with Maven exit code $LASTEXITCODE. Any report already written is preserved."
    }
} finally {
    if ($null -eq $previousBudget) {
        Remove-Item Env:I5_MAX_BUDGET_CNY -ErrorAction SilentlyContinue
    } else {
        $env:I5_MAX_BUDGET_CNY = $previousBudget
    }
}
