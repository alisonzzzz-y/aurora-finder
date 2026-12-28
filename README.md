# Aurora Finder

[![Demo: the first view with the global map, a search for Tromsø and its three key facts, the cloud and darkness forecast, the global, live and history sections, an AI answer, and the switch to Chinese](docs/media/aurora-finder-demo.gif)](https://aurora-finder.vercel.app/aurora-finder-demo.mp4)

[Watch the video / 观看视频](https://aurora-finder.vercel.app/aurora-finder-demo.mp4) · Recorded on the live site on 28 December 2026; the wait for the AI answer is shortened. / 2026 年 12 月 28 日录自正式站，AI 等待时间已剪短。

[Live demo / 在线体验](https://aurora-finder.vercel.app) · [English](#english) · [简体中文](#简体中文)

<a id="english"></a>

## English

Aurora Finder helps people explore current aurora activity and check conditions for a chosen place. Search for a city, choose the right match, and see the local forecast, cloud cover, darker hours, and when each piece of information was updated.

The global map shows modelled aurora activity. It does not tell you the exact chance of seeing aurora from the ground. Clouds, darkness, and other viewing conditions are shown separately, and some full-night results may say “Insufficient data” while the rules are being checked.

### What you can do

- Explore the global aurora map and switch between dark, street, and satellite views.
- Search for a place and choose the matching city.
- Check short-term aurora activity, cloud cover, and local darker hours when data is available.
- See the latest global activity outlook and the time and source behind the data.
- Turn on strong-activity alerts, including optional browser notifications after the page is closed when the server is configured for them.
- Switch between English and Simplified Chinese.

The bilingual AI chat can answer questions using the same current source data shown by Aurora Finder. It is read-only and does not create a viewing probability. Chat history stays in the current browser session.

### Run it locally

You will need Java 21 and Node.js 22 or newer. Start the backend and frontend in separate terminals:

```sh
cd backend
./mvnw spring-boot:run
```

```sh
cd frontend
npm install
npm run dev
```

To show the map locally, add a restricted MapTiler key as `VITE_MAPTILER_KEY` in `frontend/.env.local`. Setup details are in [API access instructions](docs/api-access.md). Do not commit this local key file.

To enable AI chat, set `OPENAI_API_KEY` on the backend. You can optionally set `OPENAI_MODEL`; the default is `gpt-6-luna`. Keep the API key in the backend or Render environment only, never in Vercel or frontend files.

### Engineering notes

The frontend uses React and TypeScript, and the backend uses Java 21 and Spring Boot. Optional MySQL storage keeps short-lived run records through Flyway migrations. GitHub Actions runs backend, frontend, and script checks. Run `bash scripts/check_local.sh` from the repository root after installing dependencies.

See the [current delivery status](docs/completion-status-2026-10-26.md) and [operations guide](docs/operations.md) for test coverage, current limitations, and remaining work, and the [database setup](docs/database-setup.md) for storage configuration.

### Data and credits

Aurora activity, weather, and place information come from separate public data services. The app shows their sources and update times so you can understand what each result is based on. The map background is provided by MapTiler. Place search uses Open-Meteo data under CC BY 4.0. Credit: Open-Meteo.

### License

The code is available under the [MIT License](LICENSE). Data from third-party services keeps its own terms and attribution requirements; the code license does not cover it.

<a id="简体中文"></a>

## 简体中文

Aurora Finder 帮助普通观测者了解当前极光活动，并查看指定地点的观测条件。搜索城市并选择正确地点后，可以查看当地极光活动、云量、较暗时段，以及各项数据的更新时间。

全球地图展示的是模型预测的极光活动，并不代表人在地面看到极光的具体概率。云量、黑暗时段等观测条件会分别展示；部分整晚结果在规则核查完成前可能显示“数据不足”。

### 目前可以做什么

- 查看全球极光地图，并切换深色、街道和卫星影像底图。
- 搜索地点，并从候选项中选择正确的城市。
- 在数据可用时查看短时极光活动、云量和当地较暗时段。
- 查看最新的全球活动趋势，以及数据来源和更新时间。
- 开启强活动提醒；服务器配置后，还可在关闭网页后收到浏览器通知。
- 在英文和简体中文之间切换。

中英双语 AI 对话可以基于 Aurora Finder 页面使用的实时来源数据回答问题。它是只读功能，不会生成个人观测概率；聊天记录只保留在当前浏览器页面中。

### 本地运行

需要 Java 21 和 Node.js 22 或更新版本。在两个终端中分别启动后端和前端：

```sh
cd backend
./mvnw spring-boot:run
```

```sh
cd frontend
npm install
npm run dev
```

如需在本地显示地图，请在 `frontend/.env.local` 中设置受来源限制的 MapTiler key，变量名为 `VITE_MAPTILER_KEY`。具体说明见 [API 获取说明](docs/api-access.md)。不要将本地 key 文件提交到 Git。

如需启用 AI 对话，请在后端设置 `OPENAI_API_KEY`。也可以用 `OPENAI_MODEL` 更换模型，默认使用 `gpt-6-luna`。API key 只能放在后端或 Render 的环境变量中，不要放进 Vercel 或前端文件。

### 工程说明

前端使用 React 和 TypeScript，后端使用 Java 21 和 Spring Boot。可选的 MySQL 存储通过 Flyway 迁移保存短期运行记录。GitHub Actions 执行后端、前端和脚本检查。安装依赖后，在仓库根目录运行 `bash scripts/check_local.sh`。

测试覆盖、当前限制和待完成工作见[当前交付状态](docs/completion-status-2026-10-26.md)与[运行说明](docs/operations.md)，存储配置见[数据库接入](docs/database-setup.md)。

### 数据与署名

极光活动、天气和地点信息来自不同的公开数据服务。页面会标明数据来源和更新时间，方便了解每项结果的依据。地图底图由 MapTiler 提供。地点搜索使用 Open-Meteo 数据，遵循 CC BY 4.0。署名：Open-Meteo。

### 许可证

代码采用 [MIT 许可证](LICENSE)。第三方服务的数据仍遵循各自的条款和署名要求，不受代码许可证覆盖。
