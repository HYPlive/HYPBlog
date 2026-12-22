param([string]$Endpoint)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
$form = New-Object System.Windows.Forms.Form
try {
    $form.Text = 'HYPBlog 本机临时授权'
    $form.Width = 580
    $form.Height = 240
    $form.StartPosition = 'CenterScreen'
    $form.FormBorderStyle = 'FixedDialog'
    $form.TopMost = $true
    $label = New-Object System.Windows.Forms.Label
    $label.SetBounds(15, 12, 540, 70)
    $label.Text = "确认下方后台地址后粘贴管理员 JWT。仅供当前 MCP 进程使用。`r`n$Endpoint"
    $box = New-Object System.Windows.Forms.TextBox
    $box.SetBounds(15, 85, 530, 30)
    $box.UseSystemPasswordChar = $true
    $box.MaxLength = 8192
    $ok = New-Object System.Windows.Forms.Button
    $ok.SetBounds(330, 135, 100, 35)
    $ok.Text = '验证并授权'
    $ok.DialogResult = 'OK'
    $cancel = New-Object System.Windows.Forms.Button
    $cancel.SetBounds(440, 135, 100, 35)
    $cancel.Text = '取消'
    $cancel.DialogResult = 'Cancel'
    $form.Controls.AddRange(@($label, $box, $ok, $cancel))
    $form.AcceptButton = $ok
    $form.CancelButton = $cancel
    if ($Endpoint -eq 'test:controls') { return }
    if (-not [Console]::IsOutputRedirected) { throw 'MCP pipe required' }
    Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class BlogWindow {
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr window, int command);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
}
"@
    $probe = $Endpoint -eq 'test:visibility'
    if ($probe) {
        $form.Text = 'HYPBlog 窗口显示测试'
        $label.Text = '窗口测试，自动关闭，无需输入。'
        $box.Enabled = $false
        $ok.Enabled = $false
    }
    # Run after the first ShowWindow call, which can inherit a hidden startup state.
    $timer = New-Object System.Windows.Forms.Timer
    $timer.Interval = 300
    $timer.Add_Tick({
        $timer.Stop()
        if ($probe -and $timer.Interval -eq 1500) { $form.Close(); return }
        $before = [BlogWindow]::IsWindowVisible($form.Handle)
        [void][BlogWindow]::ShowWindow($form.Handle, 5)
        $form.BringToFront()
        [void][BlogWindow]::SetForegroundWindow($form.Handle)
        [void]$box.Focus()
        if ($probe) {
            [Console]::Out.Write("before=$before after=$([BlogWindow]::IsWindowVisible($form.Handle))")
            $timer.Interval = 1500
            $timer.Start()
        }
    })
    $timer.Start()
    if ($form.ShowDialog() -eq 'OK') {
        [Console]::Out.Write($box.Text.Trim())
    }
} finally {
    if ($timer) { $timer.Dispose() }
    $form.Dispose()
}
