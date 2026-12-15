@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

set "FORCE_REBUILD=0"
if /i "%~1"=="--rebuild" set "FORCE_REBUILD=1"
if /i "%~1"=="-rebuild" set "FORCE_REBUILD=1"
if /i "%~1"=="/rebuild" set "FORCE_REBUILD=1"

echo ========================================================
echo   机衡 · 工业物联网设备监控与预测性维护平台（一键启动）
echo ========================================================
if "%FORCE_REBUILD%"=="1" (
  echo [模式] 已启用 --rebuild，将强制重新构建前后端最新产物。
) else (
  echo [提示] 如修改过源码，请在终端执行：启动机衡.cmd --rebuild
)

where java >nul 2>nul
if errorlevel 1 (
  echo [错误] 未检测到 java 命令，请先安装 JDK 17+ 并配置 PATH。
  pause
  exit /b 1
)

where node >nul 2>nul
if errorlevel 1 (
  echo [错误] 未检测到 node 命令，请先安装 Node.js 18+ 并配置 PATH。
  pause
  exit /b 1
)

set "NEED_BACKEND_BUILD=0"
if "%FORCE_REBUILD%"=="1" set "NEED_BACKEND_BUILD=1"
if not exist "backend\target\iiot-pm-backend-1.0.0.jar" set "NEED_BACKEND_BUILD=1"

if "%NEED_BACKEND_BUILD%"=="1" (
  echo [构建] 正在编译打包 Spring Boot 后端 JAR...
  where mvn >nul 2>nul
  if errorlevel 1 (
    echo [错误] 未检测到 mvn 命令，请先安装 Maven 3.9+ 并加入 PATH，或在 IntelliJ IDEA 中执行 package。
    pause
    exit /b 1
  )
  pushd backend
  call mvn package -DskipTests
  if errorlevel 1 (
    popd
    echo [错误] 后端构建失败，请检查 Maven 输出。
    pause
    exit /b 1
  )
  popd
) else (
  echo [复用] 检测到已有后端产物 backend\target\iiot-pm-backend-1.0.0.jar（跳过编译）
)

if not exist "frontend\node_modules\vite\bin\vite.js" (
  echo [依赖] 正在安装前端依赖...
  pushd frontend
  call npm ci --no-audit --no-fund
  if errorlevel 1 (
    popd
    echo [错误] 前端依赖安装失败，请检查 npm 输出。
    pause
    exit /b 1
  )
  popd
)

set "NEED_FRONTEND_BUILD=0"
if "%FORCE_REBUILD%"=="1" set "NEED_FRONTEND_BUILD=1"
if not exist "frontend\dist\index.html" set "NEED_FRONTEND_BUILD=1"

if "%NEED_FRONTEND_BUILD%"=="1" (
  echo [构建] 正在构建 Vue 3 前端静态产物...
  pushd frontend
  call npm run build
  if errorlevel 1 (
    popd
    echo [错误] 前端构建失败，请检查 npm 输出。
    pause
    exit /b 1
  )
  popd
) else (
  echo [复用] 检测到已有前端产物 frontend\dist\index.html（跳过构建）
)

powershell -NoProfile -Command "try { $r = Invoke-RestMethod http://127.0.0.1:8080/actuator/health -TimeoutSec 2; if ($r.status -eq 'UP') { exit 0 } else { exit 1 } } catch { exit 1 }"
if errorlevel 1 (
  echo [启动] 正在启动 Spring Boot 后端服务 http://127.0.0.1:8080 ...
  start "Jiheng Backend" /min java -jar "backend\target\iiot-pm-backend-1.0.0.jar" --spring.profiles.active=demo --server.address=127.0.0.1 --server.port=8080
) else (
  echo [提示] 检测到 8080 端口后端已在运行；若刚执行 --rebuild，请先关闭旧的 Jiheng Backend 窗口后重试。
)

echo [启动] 正在启动 Vue 3 前端服务 (http://127.0.0.1:5173)...
start "Jiheng Frontend" /min /d "%CD%\frontend" cmd /c "node node_modules\vite\bin\vite.js preview --host 127.0.0.1 --port 5173 --strictPort"

echo [等待] 正在检测前后端服务就绪状态（最多等待 60 秒）...
powershell -NoProfile -Command "for ($i=0; $i -lt 60; $i++) { try { $h = Invoke-RestMethod 'http://127.0.0.1:8080/actuator/health' -TimeoutSec 1; $f = Invoke-WebRequest 'http://127.0.0.1:5173/' -UseBasicParsing -TimeoutSec 1; if ($h.status -eq 'UP' -and $f.StatusCode -eq 200) { exit 0 } } catch { Start-Sleep 1 } }; exit 1"
if errorlevel 1 (
  echo [错误] 启动超时，请检查 Jiheng Backend / Jiheng Frontend 窗口日志。
  pause
  exit /b 1
)

echo [就绪] 正在打开浏览器：http://127.0.0.1:5173
start "" "http://127.0.0.1:5173"
exit /b 0
