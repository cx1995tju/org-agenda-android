# Org Agenda for Android

Android 上的只读 Org Agenda。应用通过 GitHub SSH Deploy key 拉取默认分支，递归读取提交树中的 `.org` 和 `.org_archive` 文件。从日程或清单点击条目，可打开该版本的原文件并定位到标题。首次同步成功后即可离线使用。

## 连接仓库

1. 输入 `git@github.com:owner/repo.git` 或 `ssh://git@github.com/owner/repo.git`。
2. 点击“显示部署公钥”并复制。在 GitHub 仓库的 **Settings → Deploy keys → Add deploy key** 中粘贴，保持 **Allow write access** 关闭。
3. 点击“拉取仓库”。之后在 Agenda 点“刷新”获取更新。应用在完整读取新提交后保存同步位置，失败时继续展示上次成功的版本。

每个仓库的私钥保存在应用私有、排除备份的目录。卸载应用会清除私钥。SSH 校验 GitHub 的 ECDSA 主机公钥。[GitHub 公布的主机密钥](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/githubs-ssh-key-fingerprints)

## 查看 Agenda

默认打开周视图。左上角可切换状态清单、project、WARNING、关键词搜索、标签／属性／状态查询、工时报表和组合视图。日期视图支持日、周、月、年、自定义天数、翻页和跳到日期。组合视图可选择并保存多个预设区块。

任务状态按桌面配置划分为 `NEXT ACTIVE TODO WATCH SOMEDAY | WAITING DONE CANCELLED`。完成清单会跳过分类名包含 daily 或 weekly 的条目。标签查询支持文件级条目、继承和局部禁用规则。关键词搜索包括归档正文。

| 操作 | 示例 |
| --- | --- |
| 标签／属性／状态查询 | `+project+EFFORT>=2/NEXT` |
| 日期属性查询 | `DEADLINE<="<tomorrow>"` |
| 结果过滤 | `+work-urgent` |
| 分类或标签名的正则 | `category~"^work"+tag~"^ready$"` |
| 标题过滤 | `/review/` |

正则转换支持常用 Vim 写法，包括大小写开关、分组、量词和 very magic 模式。依赖 Vim 编辑器上下文的表达式和完整 Vim 正则语法尚未逐项实现。

## 手机上阅读和整理日程

在原文中点“文件信息”、抽屉名称或“计划与日期”可展开元数据。点 Org 链接可在当前离线仓库中跳转，例如 `[[file:../notes.org::*会议][会议记录]]`、`[[file:plan.org::#release]]` 和 `[[id:条目ID]]`。返回可回到上次阅读的位置。

带 `SCHEDULED` 或 `DEADLINE` 的标题下有“添加到日历”。两者同时存在时可选计划日或截止日。只有日期时预填全天事件，只有开始时刻时预填一小时。固定周期交给日历作为重复事件，依赖实际完成日的 `.+` 只添加当前一次。检查后在日历应用中保存。

在左上角视图菜单选“管理自定义视图…”创建命名视图。每个区块可以选择日程、任务清单、搜索或工时报表，填写独立的查询和过滤条件，并调整顺序。保存后可从同一菜单打开；管理页可修改名称、内容或删除。自定义视图保存在设备上。

## 本地构建

需要 JDK 17、Android SDK Platform 35 和 Build Tools 34.0.0。使用 Android Studio 打开仓库，或在设置好 `ANDROID_HOME` 的终端执行：

```sh
./gradlew :core:test :app:assembleDebug
```

APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`，最低 Android 11（API 30）。`core` 包含 Org 解析、查询和日程计算；`app` 包含 Compose 界面、SSH 认证及离线仓库。

## 桌面对照

`core/src/test/resources/work.org` 是合成样本。以 2026-12-03 为基准，`reference.tsv` 记录定制 orgmode 的视图名称和原文行号。日期与状态清单按顺序对照，标签类入口按命中集合对照。要用桌面插件重新生成基准，在本仓库根目录执行（将插件路径改为实际值）：

```sh
AGENDA_FIXTURE="$PWD/core/src/test/resources/work.org" nvim --headless -u NONE \
  --cmd 'set rtp+=/path/to/orgmode' -l tools/reference.lua
```
