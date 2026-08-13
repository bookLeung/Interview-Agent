param(
    [string]$ApiBaseUrl = 'https://api.xiaomimimo.com/v1'
)

$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($ApiBaseUrl)) { throw 'MiMo API base URL is required.' }
if ($ApiBaseUrl -notin @('https://api.xiaomimimo.com/v1', 'https://token-plan-cn.xiaomimimo.com/v1')) {
    throw 'MiMo API base URL must be an official MiMo OpenAI-compatible v1 endpoint.'
}

$secureKey = Read-Host 'Enter MiMo API Key (input is hidden)' -AsSecureString
$keyPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureKey)
try {
    $env:MIMO_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($keyPointer)
    $env:MIMO_API_BASE_URL = $ApiBaseUrl
    & mvn -q -P real-mimo-smoke '-Dtest=MimoRealSmokeIT' test
    if ($LASTEXITCODE -ne 0) { throw "MiMo smoke failed with Maven exit code $LASTEXITCODE." }
} finally {
    Remove-Item Env:MIMO_API_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:MIMO_API_BASE_URL -ErrorAction SilentlyContinue
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($keyPointer)
}
