# 你的手机就是物理实验室

phyphox 使用手机的传感器测量你身边的世界：加速度、旋转、磁场、光照、气压、声音和位置。它实时显示曲线图，你还可以导出数据。教师、学生和创客用它做实验，Code on the Go 开发者也可以用它查看手机传感器报告的数据。

phyphox 由亚琛工业大学（RWTH Aachen University）开发。它是自由开源软件（GPL-3.0），无需联网即可使用。

## 你需要

- 一部 Android 手机或平板。phyphox 只显示你的手机传感器能完成的实验。
- 约 {{apk_size}} 的可用空间，用于安装包。

## 安装 phyphox

1. 点按下方的 **下载 phyphox**。文件 phyphox-{{version}}.apk 会保存到“下载”文件夹。
2. 打开该文件。如果手机询问，请允许安装来自此来源的应用，然后点按 **安装**。

> 如果手机上已经装有来自 Google Play 的 phyphox，请先卸载：此副本的签名不同，无法替换那个版本。卸载前请先导出已保存的实验。

## 使用 phyphox

1. 打开 phyphox 并选择一个实验，例如不含重力的加速度或音频示波器。
2. 点按播放按钮开始测量，再点一次停止。
3. 在各个标签页之间滑动，查看曲线图、数值和简洁视图。
4. 要保存数据，请打开菜单并选择导出数据（CSV 或 Excel）。
5. 要在电脑上查看实验，请打开菜单并开启远程访问。然后在同一网络中设备的浏览器里输入 phyphox 显示的地址。

## 下载

<div class="download-button-wrapper">
  <a href="{{apk}}" class="download-button" download>下载 phyphox {{version}}（{{apk_size}}）</a>
</div>

此副本来自 F-Droid。F-Droid 从源代码构建 phyphox 并为其签名。

- [此版本的源代码]({{source}})（{{source_size}}）

## 常见问题

<details>
<summary>phyphox 是什么？</summary>

phyphox 是亚琛工业大学（RWTH Aachen）开发的应用，能把手机变成物理实验室。它读取手机的传感器，并以实时曲线图和数值显示数据。它是自由开源软件（GPL-3.0）。

</details>

<details>
<summary>本盒中的 phyphox 可以在哪些设备上使用？</summary>

Android 手机和平板。本盒只提供 Android 版应用。iPhone 或 iPad 用户请从 App Store 获取 phyphox（需要联网）。

</details>

<details>
<summary>手机无法安装该文件，怎么办？</summary>

- 手机询问时，请允许打开该文件的浏览器或“文件”应用安装应用（设置，“安装未知应用”）。
- 如果手机上已经装有来自 Google Play 的 phyphox，请先卸载。此副本的签名不同，无法替换那个版本。卸载前请先导出已保存的实验。
- 请确认文件已完整下载，然后再次打开该文件。

</details>

<details>
<summary>使用 phyphox 需要联网吗？</summary>

不需要。实验在手机上运行，无需联网。远程访问只需要手机和另一台设备处于同一网络，不需要连接互联网。

</details>

<details>
<summary>为什么我的手机无法使用某个实验？</summary>

每个实验都需要某种传感器，而不同手机的传感器各不相同。例如，许多手机没有气压传感器。如果你的手机没有某个实验所需的传感器，就无法在这部手机上使用该实验。其他手机可能有这个传感器。

</details>

<details>
<summary>我可以保存和导出测量数据吗？</summary>

可以。打开实验的菜单并选择**导出数据**。你可以选择文件格式，例如 CSV 或 Excel，然后保存或分享该文件。

</details>

<details>
<summary>我可以在另一台设备上查看测量吗？</summary>

可以。打开实验的菜单并开启**远程访问**。phyphox 会显示一个地址。在同一网络中的电脑、平板或手机的浏览器里输入这个地址。随后该设备会显示曲线图，并可以开始和停止测量。

</details>

<details>
<summary>phyphox 免费吗？源代码在哪里？</summary>

是的，phyphox 是免费的。它是采用 GPL-3.0 许可证的开源软件。此版本的源代码就在本页：[此版本的源代码]({{source}})。

</details>

更多问题与解答（需要联网）：[phyphox.org/faq](https://phyphox.org/faq/)

## 了解更多

- [本盒中的文档](docs/)
- 开发者文档（需要联网）：[phyphox.org/docs](https://phyphox.org/docs/)
- phyphox 网站（需要联网）：[phyphox.org](https://phyphox.org/)
