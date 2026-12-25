# LearnFlow Android MVP

LearnFlow 是一个本地运行的学习视频信息流原型，配置为：新知识约 40%、复习约 60%、智能混合、视频自动播放、熟悉视频最长间隔 60 天。

## 当前实现
- 从 Android 系统文件选择器多选导入视频，并尝试持久化 URI 读取权限。
- 竖向全屏分页，上滑/下滑切换视频。
- Media3 自动播放当前页视频。
- 播放达到视频时长 80% 时记为一次有效观看；同一视频 10 分钟内不重复计数。
- 根据观看次数安排 1 小时、1、3、7、15、30、60 天复习间隔。
- 智能混合信息流：新知识目标约 40%，其余为复习；可切换新知识优先、复习优先、纯随机。
- SharedPreferences 本地保存视频 URI、名称和观看记录。
- 简单统计页。

## 环境
- Android Studio Ladybug 或更新版本
- JDK 17
- Android SDK Platform 35
- Gradle Wrapper 建议由 Android Studio 首次打开项目时自动生成

## 构建 APK
1. 解压项目 ZIP。
2. 用 Android Studio 选择 `Open`，打开 `LearnFlow` 文件夹。
3. 等待 Gradle Sync；按提示安装 Android SDK 35。
4. 选择 `Build > Build Bundle(s) / APK(s) > Build APK(s)`。
5. APK 通常生成在 `app/build/outputs/apk/debug/app-debug.apk`。
6. 将 APK 传到 Android 手机，允许该来源安装应用，然后安装。

也可在项目根目录执行（需先有 Gradle Wrapper）：

```bash
./gradlew assembleDebug
```

Windows：

```bat
gradlew.bat assembleDebug
```

## 使用
1. 打开 LearnFlow，点击“导入视频”。
2. 在系统文件选择器中多选自己的学习视频。
3. 返回首页，上下滑动切换视频；视频自动播放。
4. 点击“统计”查看新知识、待复习和熟悉中数量。

## 当前原型的边界与后续改进
- 当前“熟悉度”只是观看行为代理，不代表真正掌握知识。
- 80% 播放阈值、40/60 混合比例、复习间隔均为初始规则，可继续调整。
- 第一版采用 SharedPreferences 保存元数据；后续建议迁移 Room，并增加文件失效检测、备份导出、分类标签、收藏、删除/重新定位视频。
- 当前统计累计有效观看次数，不是严格的学习时长。
- 纯随机模式和智能模式为原型实现，后续可加入连续重复惩罚、复习到期队列和更细的衰减模型。
