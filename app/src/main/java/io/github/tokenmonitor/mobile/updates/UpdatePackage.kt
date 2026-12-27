package io.github.tokenmonitor.mobile.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import io.github.tokenmonitor.mobile.BuildConfig
import io.github.tokenmonitor.mobile.network.Problem
import java.io.File

class UpdateProvider : FileProvider()

@Suppress("DEPRECATION")
private fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28) {
    signingInfo?.apkContentsSigners
} else signatures

internal fun verifyPackage(installed: PackageInfo, apk: PackageInfo, version: String, flavor: String) {
    if (apk.packageName != installed.packageName || apk.versionName != version ||
        PackageInfoCompat.getLongVersionCode(apk) <= PackageInfoCompat.getLongVersionCode(installed)) {
        throw Problem("安装包与本应用或目标版本不符，已停止更新")
    }
    // Both variants share the same application ID and signing key.
    val xiaomi = apk.applicationInfo?.metaData?.containsKey("miuiWidgetVersion") == true
    if (xiaomi != (flavor == "xiaomi")) throw Problem("安装包与当前桌面组件版本不符，已停止更新")
    val trusted = installed.signers()
    val signers = apk.signers()
    if (trusted.isNullOrEmpty() || signers.isNullOrEmpty() || trusted.toSet() != signers.toSet()) {
        throw Problem("安装包签名与本机版本不一致，已停止更新。请勿卸载当前应用")
    }
}

@Suppress("DEPRECATION")
internal fun verifyArchive(context: Context, file: File, release: Release) {
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = pm.getPackageInfo(context.packageName, flags)
    val apk = pm.getPackageArchiveInfo(file.absolutePath, flags or PackageManager.GET_META_DATA)
        ?: throw Problem("无法读取安装包，请重新下载")
    verifyPackage(installed, apk, release.version, BuildConfig.FLAVOR)
}

internal fun installerIntent(context: Context, file: File): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
