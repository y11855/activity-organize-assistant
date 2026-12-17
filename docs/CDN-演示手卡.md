# CDN 备答卡（30 秒，老师不问就不演）

> 这段只当"被问到 CDN 怎么更新"时的备答，不是主流程。

## 一句话

> CDN 没有"同步"这个动作，只有**换 URL**：新版本 = 新 tag + 新文件名，旧文件原样留着，所以能秒回滚。

## 两条命令（30 秒）

终端在项目根目录，粘贴：

```powershell
$repo='https://cdn.jsdelivr.net/gh/y11855/activity-organize-assistant'
curl.exe -s -o NUL -w "%{http_code} %{size_download}`n" "$repo@cdn-static-v1/assets/index-DyslBFRi.js"
curl.exe -s -o NUL -w "%{http_code} %{size_download}`n" "$repo@cdn-static-v2/assets/index-CaEnYYo4.js"
```

## 预期输出

```
200 69762
200 65850
```

两个 200 = 新旧两个版本**同时在线**，文件名不同、互不覆盖 → 发新版不会让旧用户白屏。

## 被追问时（两句）

- **为什么不覆盖同名文件？** 免费 CDN 不能 purge，TTL 期间新旧混合；换 URL 最干净。
- **旧版本会消失吗？** 不删 tag 就不会，所以 tag 就是回滚点。

## 一个坑

URL 写法是 `repo@tag/路径`，**`@` 前面不能有斜杠**；写成 `repo/@tag/...` 会全 404。

---

> 更细的版本（缓存头、text/plain、404、tag 回滚）在 `docs/技术详解-答辩版.md` 的 1.13 / 1.14，被深挖时再翻，不用背。
