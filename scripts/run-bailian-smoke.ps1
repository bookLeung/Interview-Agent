param(
    [string]$ApiHost,
    [string]$WorkspaceId
)

$ErrorActionPreference = 'Stop'
$secureKey = Read-Host '请输入百炼 API Key（输入不会回显）' -AsSecureString
$keyPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureKey)

try {
    if ([string]::IsNullOrWhiteSpace($ApiHost)) {
        $ApiHost = Read-Host '请输入 API Host（完整 https://.../compatible-mode/v1）'
    }
    if ([string]::IsNullOrWhiteSpace($WorkspaceId)) {
        $WorkspaceId = Read-Host '请输入北京地域业务空间 ID'
    }
    if ([string]::IsNullOrWhiteSpace($ApiHost) -or [string]::IsNullOrWhiteSpace($WorkspaceId)) {
        throw 'API Host 和业务空间 ID 均不能为空。'
    }

    $env:DASHSCOPE_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($keyPointer)
    $env:BAILIAN_API_HOST = $ApiHost
    $env:BAILIAN_WORKSPACE_ID = $WorkspaceId

    & mvn -q -P real-bailian-smoke '-Dtest=BailianRealSmokeIT' test
    if ($LASTEXITCODE -ne 0) {
        throw "真实百炼烟雾测试失败，Maven 退出码：$LASTEXITCODE"
    }
} finally {
    Remove-Item Env:DASHSCOPE_API_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:BAILIAN_API_HOST -ErrorAction SilentlyContinue
    Remove-Item Env:BAILIAN_WORKSPACE_ID -ErrorAction SilentlyContinue
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($keyPointer)
}
