# 古旧 PDF Android 客户端

面向 7 英寸低内存平板的原生 Kotlin 客户端。最低支持 Android 7.0（API 24），使用 Views/XML、RecyclerView、Retrofit/OkHttp、协程和系统 `PdfRenderer`。

## 本地配置

应用的核心远程浏览和下载使用 `X-App-Token`。不要把真实令牌提交到仓库。

在 `android/local.properties` 中配置：

```properties
sdk.dir=C\:\\Users\\admin\\AppData\\Local\\Android\\Sdk
APP_CLIENT_TOKEN=replace-with-real-app-token
APP_UPLOAD_TOKEN=replace-with-upload-only-token
```

也可以使用 Gradle 参数或环境变量：

```powershell
.\gradlew.bat assembleDebug -PAPP_CLIENT_TOKEN=$env:APP_CLIENT_TOKEN
```

读取优先级为 Gradle 参数、`android/local.properties`、同名环境变量。只读令牌和仅上传令牌只会进入本机构建的 `BuildConfig`，`local.properties` 已被忽略。

服务器地址仍可在应用“设置”页修改。Debug 与 Release 默认都使用 `https://pdf.gujiu502.top/`，并统一禁止明文 HTTP。可选登录页面保存的是 JWT，使用 Android Keystore 加密，仅用于需要账户身份的管理功能。

本地书库可通过系统文件选择器把 PDF 分块上传到服务器根目录。阅读器采用沉浸式全屏画布和可展开的圆形悬浮工具，提供浏览、画笔、高亮、橡皮、颜色、粗细、撤销、重做、清空本页和适合页面。浏览模式支持左右滑动翻页，页码仅在切页后显示 3 秒。批注保存在同名侧车 JSON 中，不重写 PDF；上传和下载均带重试，大文件上传使用服务端返回的分块大小。

## 构建与测试

```powershell
cd D:\下载\adapp\android
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

## 安装到测试平板

当前测试设备序列号为 `hz51062134232770`：

```powershell
adb -s hz51062134232770 install -r app\build\outputs\apk\debug\app-debug.apk
adb -s hz51062134232770 shell am start -n com.gujiu.pdf/.ui.MainActivity
```

PDF 保存于应用专属外部目录的 `PDF/` 下。下载先写入 `.part`，完成后同目录原子重命名；手写批注保存为同名 `.annotations.json` 侧车文件。卸载应用会删除这些应用专属文件。
