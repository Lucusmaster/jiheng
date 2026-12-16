
<template>
  <div class="jiheng-sheet">
    <!-- Top Blueprint Header -->
    <header class="jh-header">
      <div class="jh-brand">
        <i class="brandmark">≋</i>
        <strong>机衡</strong>
        <span class="jh-tag">真实后端联动 · 实时 + 历史回放</span>
      </div>

      <nav class="jh-tabs" aria-label="机衡工作台区域">
        <button
          v-for="t in subTabs"
          :key="t.key"
          type="button"
          class="jh-tab"
          :class="{ active: activeSubTab === t.key }"
          @click="activeSubTab = t.key"
        >
          {{ t.label }}
        </button>
      </nav>

      <div class="jh-right">
        <span class="ws-pill" :class="{ live: wsConnected }">
          <i class="ws-dot"></i>{{ wsConnected ? 'WebSocket 实时同步' : '重连中' }}
        </span>
        <span class="jh-clock">{{ displayClock }}</span>
      </div>
    </header>

    <div class="jh-headline">
      <div>
        <div class="eyeline">装配一厂　/　输送车间 · {{ selectedDevice?.location || '输送二线' }}</div>
        <h1>{{ currentTabTitle }}</h1>
      </div>
      <div class="jh-quick-actions">
        <button
          v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')"
          type="button"
          class="jh-btn danger"
          :disabled="busyAction"
          @click="triggerScenario('FAULT_SPIKE')"
        >
          注入过热故障（真实入库）
        </button>
        <button
          v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')"
          type="button"
          class="jh-btn"
          :disabled="busyAction"
          @click="triggerScenario('RECOVERY_COOLING')"
        >
          注入维修后降温
        </button>
        <button type="button" class="jh-btn" @click="refreshAll">刷新数据</button>
      </div>
    </div>

    <!-- =========================================================== -->
    <!-- A · 产线现场（等距蓝图 + 实时读数卡片 + 真实历史回放条） -->
    <!-- =========================================================== -->
    <div v-show="activeSubTab === 'line'">
      <div class="jh-deck">
        <section class="jh-panel jh-scene">
          <div class="jh-brow">
            <h2>输送车间</h2>
            <span class="mono-tag">{{ motorNodes.length }} 台电机 · 点击或键盘切换定位</span>
          </div>

          <svg viewBox="55 0 775 375" class="jh-map" aria-label="可选择的输送车间电机蓝图">
            <defs>
              <linearGradient id="jh-floor" x2="1" y2="1">
                <stop stop-color="#4975bd" />
                <stop offset="1" stop-color="#375fab" />
              </linearGradient>
              <linearGradient id="jh-steel" x2="0" y2="1">
                <stop stop-color="#ffffff" />
                <stop offset=".4" stop-color="#a7c9f4" />
                <stop offset="1" stop-color="#2852a2" />
              </linearGradient>
              <linearGradient id="jh-fin">
                <stop stop-color="#395fa7" />
                <stop offset=".55" stop-color="#e3f0ff" />
                <stop offset="1" stop-color="#486fb2" />
              </linearGradient>
              <radialGradient id="jh-heat">
                <stop stop-color="#ff6c4c" stop-opacity=".88" />
                <stop offset="1" stop-color="#ff332c" stop-opacity="0" />
              </radialGradient>
            </defs>

            <!-- Isometric workshop floor -->
            <polygon points="419,34 833,214 521,357 107,177" fill="url(#jh-floor)" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
            <polygon points="833,214 521,357 521,373.1 833,230.1" fill="#112d69" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
            <polygon points="521,357 107,177 107,193.1 521,373.1" fill="#1e448c" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />

            <!-- Blueprint Grid Lines -->
            <g stroke="#7099d0" stroke-width="0.65" fill="none">
              <path v-for="i in 19" :key="'ga-' + i" :d="`M${419 + (i - 1) * 23},${34 + (i - 1) * 10} L${107 + (i - 1) * 23},${177 + (i - 1) * 10}`" />
              <path v-for="i in 14" :key="'gb-' + i" :d="`M${419 - (i - 1) * 24},${34 + (i - 1) * 11} L${833 - (i - 1) * 24},${214 + (i - 1) * 11}`" />
            </g>

            <!-- Conveyor Data Streams -->
            <path d="M367.6,78.1 L735.6,238.1 L699.6,254.6 L331.6,94.6" fill="none" stroke="#132f70" stroke-width="9" />
            <path d="M367.6,78.1 L735.6,238.1 L699.6,254.6 L331.6,94.6" fill="none" stroke="#8cc3ff" stroke-width="3" />
            <path d="M367.6,78.1 L735.6,238.1 L699.6,254.6 L331.6,94.6" fill="none" stroke="#ffffff" stroke-width="2" class="flow" />

            <path d="M245.2,134.2 L613.2,294.2 L577.2,310.7 L209.2,150.7" fill="none" stroke="#132f70" stroke-width="9" />
            <path d="M245.2,134.2 L613.2,294.2 L577.2,310.7 L209.2,150.7" fill="none" stroke="#8cc3ff" stroke-width="3" />
            <path d="M245.2,134.2 L613.2,294.2 L577.2,310.7 L209.2,150.7" fill="none" stroke="#ffffff" stroke-width="2" class="flow" />

            <!-- 6 Interactive Isometric Motors bound to REAL backend devices -->
            <g
              v-for="node in motorNodes"
              :key="node.code"
              class="motor"
              :class="{
                chosen: selectedCode === node.code,
                alerted: isMotorAlerted(node.code),
                offline: getMotorStatus(node.code) === 'OFFLINE',
                maint: getMotorStatus(node.code) === 'MAINTENANCE'
              }"
              role="button"
              tabindex="0"
              :aria-label="`查看 ${node.code} 输送电机`"
              @click="selectMotor(node.code)"
              @keydown.enter.prevent="selectMotor(node.code)"
              @keydown.space.prevent="selectMotor(node.code)"
            >
              <g :transform="`translate(${node.cx} ${node.cy})`" pointer-events="none">
                <ellipse class="pick" rx="65" ry="29" />
                <g class="hotFx">
                  <ellipse rx="77" ry="40" fill="url(#jh-heat)" />
                  <g class="ripple"><ellipse rx="67" ry="28" /></g>
                  <g class="ripple second"><ellipse rx="67" ry="28" /></g>
                </g>
              </g>

              <!-- Pedestal -->
              <polygon :points="`${node.cx - 4.2},${node.cy - 37.1} ${node.cx + 84.3},${node.cy + 1.4} ${node.cx + 13.6},${node.cy + 33.9} ${node.cx - 75},${node.cy - 4.6}`" fill="#6589bf" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
              <polygon :points="`${node.cx + 84.3},${node.cy + 1.4} ${node.cx + 13.6},${node.cy + 33.9} ${node.cx + 13.6},${node.cy + 39.4} ${node.cx + 84.3},${node.cy + 6.9}`" fill="#23478b" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
              <polygon :points="`${node.cx + 13.6},${node.cy + 33.9} ${node.cx - 75},${node.cy - 4.6} ${node.cx - 75},${node.cy + 0.9} ${node.cx + 13.6},${node.cy + 39.4}`" fill="#31599a" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
              <polygon :points="`${node.cx - 3.5},${node.cy - 36.8} ${node.cx + 60.9},${node.cy - 8.8} ${node.cx + 17.7},${node.cy + 11} ${node.cx - 46.7},${node.cy - 17}`" fill="#aec7e7" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
              <polygon :points="`${node.cx + 60.9},${node.cy - 8.8} ${node.cx + 17.7},${node.cy + 11} ${node.cx + 17.7},${node.cy + 20.7} ${node.cx + 60.9},${node.cy + 0.9}`" fill="#355a9f" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />
              <polygon :points="`${node.cx + 17.7},${node.cy + 11} ${node.cx - 46.7},${node.cy - 17} ${node.cx - 46.7},${node.cy - 7.3} ${node.cx + 17.7},${node.cy + 20.7}`" fill="#5479b3" stroke="#cbdffc" stroke-opacity=".34" stroke-width=".75" />

              <!-- Motor Cylinder + Cooling Fins -->
              <g :transform="`translate(${node.cx} ${node.cy - 15}) rotate(24)`" class="motor-body">
                <path d="M-34 -18H23Q42 -18 42 0T23 18H-34Z" fill="url(#jh-steel)" stroke="#f1f8ff" stroke-width=".8" />
                <ellipse v-for="fx in finXs" :key="fx" :cx="fx" rx="7" ry="19" fill="url(#jh-fin)" stroke="#e0edff" stroke-width=".8" />
                <ellipse cx="24" rx="11" ry="18" fill="#c2d9f9" stroke="#ffffff" />
                <ellipse cx="25" rx="7" ry="12" fill="#172f64" />
                <path d="M25 -6h11q6 6 0 12H25" fill="#c0d5ee" />
                <path d="M-30 -17h12v7h-12z" fill="#f7fbff" />
              </g>

              <text :x="node.cx" :y="node.cy + 31" class="idplate">{{ node.code }}</text>
            </g>

            <!-- Dynamic Alarm Callout Overlay on primary alerted motor -->
            <g v-if="primaryAlertedNode" class="alarm-overlay" pointer-events="none">
              <g :transform="`translate(${primaryAlertedNode.cx} ${primaryAlertedNode.cy - 8})`">
                <g transform="scale(1 .40)">
                  <circle class="orbit" r="84" fill="none" stroke="#ff7050" stroke-width="3" stroke-dasharray="29 8 2 8" />
                  <circle class="orbit back" r="97" fill="none" stroke="#ffd7ad" stroke-width="1" stroke-dasharray="7 22" />
                </g>
              </g>
              <path :d="`M${primaryAlertedNode.cx} ${primaryAlertedNode.cy - 35} L${primaryAlertedNode.cx + 18} ${Math.max(40, primaryAlertedNode.cy - 140)} H${primaryAlertedNode.cx + 115}`" fill="none" stroke="#fff1cf" />
              <circle :cx="primaryAlertedNode.cx" :cy="primaryAlertedNode.cy - 35" r="3" fill="#fff4cb" />
              <g :transform="`translate(${primaryAlertedNode.cx + 18} ${Math.max(10, primaryAlertedNode.cy - 174)})`">
                <path d="M0 0h148l7 7v24H0z" fill="#a62d24" stroke="#fff1ca" />
                <text x="12" y="21" font-size="14" font-weight="700" fill="#fff8e6">{{ primaryAlertedNode.code }}　过热告警</text>
              </g>
            </g>
          </svg>

          <div class="jh-scenefoot">
            <span><i class="dot"></i>青白框 · 当前选中</span>
            <span><i class="dot amber"></i>过热告警</span>
            <span style="margin-left: auto">已入库遥测 {{ stats.acceptedCount ?? 0 }} · 去重 {{ stats.duplicateCount ?? 0 }} · 乱序 {{ stats.outOfOrderCount ?? 0 }}</span>
          </div>
        </section>

        <!-- Right Readout Card -->
        <aside class="jh-panel jh-info" :class="{ warn: isSelectedWarn }">
          <div class="jh-split" style="border-top: 0">
            <h2>{{ selectedDevice?.deviceName || `${selectedCode} 输送电机` }}</h2>
            <span class="jh-flag">{{ selectedStatusText }}</span>
          </div>

          <div class="jh-read">
            <span>{{ displayTemp !== null ? displayTemp.toFixed(1) : '--' }}</span>
            <small> °C</small>
          </div>

          <svg class="jh-spark" viewBox="0 0 260 44" preserveAspectRatio="none">
            <path :d="sparkPath" fill="none" :stroke="isSelectedWarn ? '#b63126' : '#184cb0'" stroke-width="2.2" />
          </svg>

          <p class="jh-brief">{{ triggerBasisText }}</p>

          <div class="jh-split"><span>振动速度</span><b>{{ displayVibration }}</b></div>
          <div class="jh-split"><span>运行电流</span><b>{{ displayCurrent }}</b></div>
          <div class="jh-split">
            <span>预测风险分</span>
            <b :style="{ color: riskColor(latestPred?.riskLevel) }">
              {{ latestPred ? `${latestPred.riskScore} 分 (${latestPred.riskLevel})` : '--' }}
            </b>
          </div>
          <div class="jh-split"><span>采集时间</span><b class="mono">{{ displayCollectedAt }}</b></div>
          <div class="jh-split"><span>端到端接入延迟</span><b class="mono">{{ displayDelayMs }} ms</b></div>
        </aside>
      </div>

      <!-- Real DB Playback Console -->
      <section class="jh-panel jh-console">
        <div class="jh-playbar">
          <button type="button" class="jh-btn primary" @click="toggleReplay">
            {{ isReplaying ? '暂停回放' : replayMode ? '继续回放' : '回放历史序列' }}
          </button>
          <button v-if="replayMode" type="button" class="jh-btn" @click="exitReplayToLive">
            切回实时模式
          </button>
          <input
            v-model.number="cursorIndex"
            type="range"
            :min="0"
            :max="Math.max(0, tempHistory.length - 1)"
            :disabled="tempHistory.length === 0"
            @input="onScrub"
          />
          <span class="mono">{{ tempHistory.length > 0 ? `${cursorIndex + 1} / ${tempHistory.length} 点` : '0 点' }}</span>
        </div>
        <div class="jh-console-foot">
          <span>数据源：真实 MySQL / H2 <code>telemetry_record</code> 历史表（按设备 <code>collected_at</code> 排序）</span>
          <span>模式：<strong>{{ replayMode ? '历史回放游标' : '实时 WebSocket 跟随' }}</strong></span>
        </div>
      </section>
    </div>

    <!-- =========================================================== -->
    <!-- B · 波形诊断（真实历史曲线 + 75℃/70℃ 阈值线 + 拖动游标） -->
    <!-- =========================================================== -->
    <div v-show="activeSubTab === 'diagnosis'">
      <section class="jh-panel" style="padding-bottom: 14px">
        <div class="jh-brow light">
          <h2>{{ selectedCode }} 轴承温度诊断波形</h2>
          <small>T-04 阈值 75 °C · 恢复线 70 °C · 拖动曲线查看逐点入库证据</small>
        </div>

        <svg
          ref="plotRef"
          class="jh-plot"
          viewBox="0 0 700 275"
          @pointerdown="startPlotScrub"
          @pointermove="movePlotScrub"
        >
          <defs>
            <linearGradient id="jh-area" x2="0" y2="1">
              <stop stop-color="#4c80d6" stop-opacity=".45" />
              <stop offset="1" stop-color="#86a8e0" stop-opacity="0" />
            </linearGradient>
          </defs>
          <!-- Y Grid: 45° to 95° -->
          <path d="M48 228H680" stroke="#cbd3df" /><text x="10" y="232">45°</text>
          <path d="M48 188H680" stroke="#cbd3df" /><text x="10" y="192">55°</text>
          <path d="M48 148H680" stroke="#cbd3df" /><text x="10" y="152">65°</text>
          <path d="M48 128H680" stroke="#687784" stroke-dasharray="4 5" /><text x="54" y="123">70 °C 解除</text>
          <path d="M48 108H680" stroke="#b93329" stroke-dasharray="5 4" /><text x="10" y="112" fill="#b93329">75°</text>
          <path d="M48 68H680" stroke="#cbd3df" /><text x="10" y="72">85°</text>
          <path d="M48 28H680" stroke="#cbd3df" /><text x="10" y="32">95°</text>

          <path :d="plotAreaPath" fill="url(#jh-area)" />
          <path :d="plotLinePath" fill="none" stroke="#194cb0" stroke-width="2.8" />

          <line v-if="cursorPoint" :x1="cursorPoint.x" :x2="cursorPoint.x" y1="22" y2="228" stroke="#35558a" stroke-dasharray="3 4" />
          <circle v-if="cursorPoint" :cx="cursorPoint.x" :cy="cursorPoint.y" r="6" fill="#ffeadb" stroke="#a12f28" stroke-width="3" />

          <text x="48" y="256">{{ tempHistory.length ? shortTime(tempHistory[0].collectedAt) : '--:--' }}</text>
          <text x="340" y="256">{{ tempHistory.length ? shortTime(tempHistory[Math.floor(tempHistory.length / 2)].collectedAt) : '--:--' }}</text>
          <text x="625" y="256">{{ tempHistory.length ? shortTime(tempHistory[tempHistory.length - 1].collectedAt) : '--:--' }}</text>
        </svg>

        <div class="jh-proof-bar">
          <span v-if="activeSample">
            当前采样点：<strong>{{ Number(activeSample.metricValue).toFixed(2) }} °C</strong> ·
            采集时间 <code class="mono">{{ formatTime(activeSample.collectedAt) }}</code> ·
            接收时间 <code class="mono">{{ formatTime(activeSample.receivedAt) }}</code> ·
            延迟 <strong>{{ activeSample.ingestDelayMs }} ms</strong> ·
            乱序标记 <strong>{{ activeSample.isOutOfOrder === 1 ? '是(乱序补录)' : '否' }}</strong>
          </span>
          <span v-else>暂无历史采样点，请点击右上角注入数据或等待实时遥测流入。</span>
          <button type="button" class="jh-btn primary" @click="activeSubTab = 'work'">
            查看对应维修交接 →
          </button>
        </div>
      </section>

      <!-- Explainable Risk Breakdown Card -->
      <section class="jh-panel" style="margin-top: 14px; padding: 18px 22px">
        <div class="jh-split" style="border-top: 0; margin-bottom: 10px">
          <h3 style="margin: 0">可解释预测性维护依据（{{ latestPred?.algorithmVersion || 'zscore-slope-explainable-v1.0' }}）</h3>
          <button
            v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')"
            type="button"
            class="jh-btn"
            @click="reevaluateSelected"
          >
            立即重算风险分
          </button>
        </div>
        <p style="margin: 0 0 12px; color: #4b5a70; font-size: 13px">
          {{ latestPred?.recommendation || '点击“立即重算风险分”生成基于当前滑动窗口的可解释风险评估。' }}
        </p>
        <div v-if="parsedExplainable?.scoreBreakdown" class="factor-pills">
          <div class="f-pill">Z-Score 异常偏离：<b>{{ parsedExplainable.scoreBreakdown.zScoreDeviation }}</b> / 45</div>
          <div class="f-pill">线性趋势斜率：<b>{{ parsedExplainable.scoreBreakdown.trendSlope }}</b> / 35</div>
          <div class="f-pill">阈值逼近与24h告警：<b>{{ parsedExplainable.scoreBreakdown.proximityAndAlerts }}</b> / 20</div>
          <div class="f-pill">综合风险评级：<b :style="{ color: riskColor(latestPred?.riskLevel) }">{{ latestPred?.riskScore }} ({{ latestPred?.riskLevel }})</b></div>
        </div>
      </section>
    </div>

    <!-- =========================================================== -->
    <!-- C · 维修交接（真实 RBAC 鉴权 + 真实告警/工单状态机流转） -->
    <!-- =========================================================== -->
    <div v-show="activeSubTab === 'work'" class="jh-work-grid">
      <section class="jh-panel jh-work-card">
        <div class="jh-split" style="border-top: 0">
          <h2>{{ selectedCode }} 输送电机</h2>
          <small>真实数据库工单交接</small>
        </div>

        <div class="role-banner">
          <span>当前登录身份：<strong>{{ auth.user?.realName }}</strong>（{{ currentRoleLabel }}）</span>
          <el-button link type="primary" size="small" @click="switchAccount">切换角色账号演示权限</el-button>
        </div>

        <div class="jh-ticket-stage">{{ handoffStageLabel }}</div>

        <div class="jh-rail">
          <i :class="{ on: handoffStep >= 1 }"></i>
          <i :class="{ on: handoffStep >= 2 }"></i>
          <i :class="{ on: handoffStep >= 3 }"></i>
          <i :class="{ on: handoffStep >= 4 }"></i>
        </div>

        <div class="meta-lines">
          <div>设备运行状态：<strong>{{ selectedDevice?.onlineStatus || '--' }}</strong>（当前温度 {{ displayTemp !== null ? displayTemp.toFixed(1) : '--' }} °C）</div>
          <div v-if="activeAlert">关联告警编号：<code class="mono">{{ activeAlert.alertNo }}</code>（{{ activeAlert.status }} / {{ activeAlert.severity }}）</div>
          <div v-if="activeOrder">关联工单编号：<code class="mono">{{ activeOrder.orderNo }}</code>（{{ activeOrder.status }}）</div>
          <div v-if="activeOrder?.assigneeId">当前维修员：<strong>{{ technicianName(activeOrder.assigneeId) }}</strong></div>
          <div v-if="activeOrder?.repairMinutes">本次修复耗时 MTTR：<strong>{{ activeOrder.repairMinutes }} 分钟</strong></div>
        </div>

        <p class="jh-brief" style="margin-top: 10px">{{ handoffHint }}</p>

        <!-- Real Completion Form when Order is IN_PROGRESS -->
        <div v-if="activeOrder && activeOrder.status === 'IN_PROGRESS'" class="repair-form">
          <label>故障根因<input v-model="repairForm.faultReason" class="jh-input" placeholder="如：冷却风扇积尘导致轴承温升" /></label>
          <label>处理步骤与复测结果<input v-model="repairForm.resolutionSteps" class="jh-input" placeholder="如：清理风道、加注润滑脂，空载复测 61.5℃ 正常" /></label>
          <label>消耗备件<input v-model="repairForm.spareParts" class="jh-input" placeholder="如：耐高温润滑脂 200g, 滤网×1" /></label>
        </div>

        <div
          v-if="(!activeOrder && activeAlert && activeAlert.status !== 'CLOSED') || activeOrder?.status === 'PENDING'"
          class="repair-form technician-picker"
        >
          <label>
            指派维修人员
            <select v-model="selectedTechnicianId" class="jh-input" :disabled="technicians.length === 0">
              <option :value="null">请选择维修人员</option>
              <option v-for="technician in technicians" :key="technician.id" :value="technician.id">
                {{ technician.realName || technician.username }}
              </option>
            </select>
          </label>
          <small v-if="technicians.length === 0" class="picker-hint">暂无可用维修员，请先确认维修员账号已初始化。</small>
        </div>

        <div style="display: flex; gap: 10px; margin-top: 14px; flex-wrap: wrap">
          <button
            v-if="handoffActionLabel"
            type="button"
            class="jh-btn primary"
            :disabled="!canAdvanceHandoff || busyAction"
            @click="executeHandoffStep"
          >
            {{ handoffActionLabel }}
          </button>
          <button
            v-if="!activeAlert && !activeOrder && auth.hasAnyRole('ADMIN', 'ENGINEER')"
            type="button"
            class="jh-btn danger"
            :disabled="busyAction"
            @click="triggerScenario('FAULT_SPIKE')"
          >
            先为 {{ selectedCode }} 注入过热告警
          </button>
        </div>
      </section>

      <section class="jh-panel" style="padding: 20px 24px">
        <div class="jh-split" style="border-top: 0; margin-bottom: 12px">
          <h2>真实事件与工单履历</h2>
          <small>来源：alert_event + maintenance_history</small>
        </div>
        <ul v-if="combinedTimeline.length > 0" class="jh-hist">
          <li v-for="(item, idx) in combinedTimeline" :key="idx">
            <b class="mono">{{ item.time }}</b>
            <span>{{ item.text }}</span>
          </li>
        </ul>
        <el-empty v-else description="当前设备暂无活跃告警或工单记录" :image-size="64" />
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElNotification } from 'element-plus'
import { alertApi, authApi, deviceApi, maintenanceApi, predictionApi, simulatorApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const router = useRouter()

const subTabs = [
  { key: 'line', label: 'A · 产线现场' },
  { key: 'diagnosis', label: 'B · 波形诊断' },
  { key: 'work', label: 'C · 维修交接' }
] as const

const activeSubTab = ref<'line' | 'diagnosis' | 'work'>('line')
const finXs = [-29, -24, -19, -14, -9, -4, 1, 6, 11, 16, 21]

const motorNodes = [
  { code: 'M-01', cx: 445.8, cy: 108.6 },
  { code: 'M-02', cx: 552.7, cy: 155.1 },
  { code: 'M-03', cx: 659.6, cy: 201.6 },
  { code: 'M-06', cx: 323.4, cy: 164.7 },
  { code: 'M-07', cx: 430.3, cy: 211.2 },
  { code: 'M-08', cx: 537.3, cy: 257.6 }
]

const devices = ref<any[]>([])
const selectedCode = ref('M-07')
const latestMetrics = ref<any[]>([])
const tempHistory = ref<any[]>([])
const alerts = ref<any[]>([])
const orders = ref<any[]>([])
const technicians = ref<any[]>([])
const selectedTechnicianId = ref<number | null>(null)
const orderHistory = ref<any[]>([])
const predictions = ref<any[]>([])
const stats = ref<any>({})
const wsConnected = ref(false)
const busyAction = ref(false)

// Live vs DB history replay
const replayMode = ref(false)
const isReplaying = ref(false)
const cursorIndex = ref(0)
let replayTimer: number | null = null
let ws: WebSocket | null = null
const plotRef = ref<SVGSVGElement | null>(null)

const repairForm = reactive({
  faultReason: '冷却风扇积尘并伴随轴承润滑脂劣化，引起持续温升',
  resolutionSteps: '停机清理冷却风道、补充耐高温润滑脂，空载试运行复测温度降至 61.5 °C',
  spareParts: '耐高温润滑脂 200g, 风道滤网 ×1'
})

const currentTabTitle = computed(() => {
  if (activeSubTab.value === 'diagnosis') return '波形诊断'
  if (activeSubTab.value === 'work') return '维修交接'
  return '产线现场'
})

const roleMap: Record<string, string> = {
  ADMIN: '平台管理员',
  ENGINEER: '设备工程师',
  TECHNICIAN: '维修人员',
  SUPERVISOR: '生产主管'
}
const currentRoleLabel = computed(() => auth.roles.map((r) => roleMap[r] || r).join(' / '))

const selectedDevice = computed(() => devices.value.find((d) => d.deviceCode === selectedCode.value))
const activeSample = computed(() => {
  if (tempHistory.value.length === 0) return null
  const idx = replayMode.value ? Math.min(cursorIndex.value, tempHistory.value.length - 1) : tempHistory.value.length - 1
  return tempHistory.value[Math.max(0, idx)]
})

const activeAlert = computed(() => {
  const devId = selectedDevice.value?.id
  if (!devId) return null
  return alerts.value.find((a) => a.deviceId === devId && a.status !== 'CLOSED') ||
    alerts.value.find((a) => a.deviceId === devId) || null
})

const activeOrder = computed(() => {
  const devId = selectedDevice.value?.id
  if (!devId) return null
  if (activeAlert.value?.maintenanceOrderId) {
    const byId = orders.value.find((o) => o.id === activeAlert.value.maintenanceOrderId)
    if (byId) return byId
  }
  return orders.value.find((o) => o.deviceId === devId && o.status !== 'CLOSED' && o.status !== 'CANCELLED') ||
    orders.value.find((o) => o.deviceId === devId) || null
})

const latestPred = computed(() => {
  const devId = selectedDevice.value?.id
  return predictions.value.find((p) => p.deviceId === devId) || null
})

const parsedExplainable = computed(() => {
  try {
    return latestPred.value?.explainableFactors ? JSON.parse(latestPred.value.explainableFactors) : null
  } catch {
    return null
  }
})

function getDeviceByCode(code: string) {
  return devices.value.find((d) => d.deviceCode === code)
}

function technicianName(id?: number | null) {
  if (!id) return '--'
  const technician = technicians.value.find((item) => item.id === id)
  return technician?.realName || technician?.username || `用户 ${id}`
}

async function loadTechnicians() {
  if (!auth.hasAnyRole('ADMIN', 'ENGINEER', 'SUPERVISOR')) return
  try {
    const response = await authApi.listUsers('TECHNICIAN')
    technicians.value = response.data || []
    if (!selectedTechnicianId.value && technicians.value.length > 0) {
      selectedTechnicianId.value = technicians.value[0].id
    }
  } catch {
    technicians.value = []
  }
}

function getMotorStatus(code: string) {
  return getDeviceByCode(code)?.onlineStatus || 'OFFLINE'
}

function isMotorAlerted(code: string) {
  const d = getDeviceByCode(code)
  if (!d) return false
  if (d.onlineStatus === 'FAULT') return true
  return alerts.value.some((a) => a.deviceId === d.id && ['OPEN', 'ACKNOWLEDGED', 'ESCALATED'].includes(a.status))
}

const primaryAlertedNode = computed(() => {
  const selectedNode = motorNodes.find((n) => n.code === selectedCode.value)
  if (selectedNode && isMotorAlerted(selectedNode.code)) return selectedNode
  return motorNodes.find((n) => isMotorAlerted(n.code)) || null
})

const displayTemp = computed<number | null>(() => {
  if (replayMode.value && activeSample.value) return Number(activeSample.value.metricValue)
  const m = latestMetrics.value.find((x) => x.metricCode === 'temperature')
  if (m?.value != null) return Number(m.value)
  return activeSample.value ? Number(activeSample.value.metricValue) : null
})

const displayVibration = computed(() => {
  const m = latestMetrics.value.find((x) => x.metricCode === 'vibration')
  return m?.value != null ? `${Number(m.value).toFixed(2)} ${m.unit || 'mm/s'}` : '--'
})

const displayCurrent = computed(() => {
  const m = latestMetrics.value.find((x) => x.metricCode === 'current')
  return m?.value != null ? `${Number(m.value).toFixed(1)} ${m.unit || 'A'}` : '--'
})

const displayCollectedAt = computed(() => {
  if (replayMode.value && activeSample.value) return formatTime(activeSample.value.collectedAt)
  const m = latestMetrics.value.find((x) => x.metricCode === 'temperature')
  return formatTime(m?.collectedAt || selectedDevice.value?.lastSeenAt)
})

const displayDelayMs = computed(() => {
  if (replayMode.value && activeSample.value) return activeSample.value.ingestDelayMs ?? 0
  const m = latestMetrics.value.find((x) => x.metricCode === 'temperature')
  return m?.ingestDelayMs ?? 0
})

const displayClock = computed(() => {
  const t = displayCollectedAt.value
  return t.length >= 19 ? t.slice(11, 19) : '--:--:--'
})

const isSelectedWarn = computed(() => {
  if (displayTemp.value !== null && displayTemp.value >= 75) return true
  return isMotorAlerted(selectedCode.value)
})

const selectedStatusText = computed(() => {
  if (isSelectedWarn.value) return '高温告警'
  const st = selectedDevice.value?.onlineStatus
  if (st === 'MAINTENANCE') return '维修中'
  if (st === 'OFFLINE') return '已离线'
  return '运行正常'
})

const triggerBasisText = computed(() => {
  if (activeAlert.value && activeAlert.value.status !== 'CLOSED') {
    return `${activeAlert.value.alertNo} · ${activeAlert.value.triggerReason}`
  }
  return '规则 T-04 监测中：连续超 75 °C 触发严重告警，维修降温至 70 °C 以下可复核关闭。'
})

// Sparkline from real DB history
const sparkPath = computed(() => {
  const pts = tempHistory.value.slice(-30)
  if (pts.length < 2) return 'M0,22 L260,22'
  return 'M' + pts.map((p, i) => {
    const x = (i * 260) / (pts.length - 1)
    const v = Number(p.metricValue)
    const y = Math.max(4, Math.min(40, 40 - ((v - 48) / 42) * 34))
    return `${x.toFixed(1)},${y.toFixed(1)}`
  }).join(' L')
})

// Plot SVG geometry (45°..95° mapped to y=228..28)
const plotCoords = computed(() => {
  const pts = tempHistory.value
  if (pts.length === 0) return []
  return pts.map((p, i) => {
    const x = pts.length === 1 ? 48 : 48 + (i * 632) / (pts.length - 1)
    const v = Number(p.metricValue)
    const y = Math.max(18, Math.min(228, 228 - (v - 45) * 4))
    return { x, y, raw: p }
  })
})

const plotLinePath = computed(() => {
  if (plotCoords.value.length < 2) return ''
  return 'M' + plotCoords.value.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' L')
})

const plotAreaPath = computed(() => {
  if (plotCoords.value.length < 2) return ''
  const last = plotCoords.value[plotCoords.value.length - 1]
  return `${plotLinePath.value} L${last.x.toFixed(1)},228 L48,228 Z`
})

const cursorPoint = computed(() => {
  if (plotCoords.value.length === 0) return null
  const idx = replayMode.value ? Math.min(cursorIndex.value, plotCoords.value.length - 1) : plotCoords.value.length - 1
  return plotCoords.value[Math.max(0, idx)]
})

// Real RBAC Work Order Handoff state
const handoffStep = computed(() => {
  if (activeOrder.value) {
    switch (activeOrder.value.status) {
      case 'PENDING': return 1
      case 'ASSIGNED': return 1
      case 'IN_PROGRESS': return 2
      case 'COMPLETED': return 3
      case 'CLOSED': return 4
    }
  }
  return 0
})

const handoffStageLabel = computed(() => {
  if (activeOrder.value) {
    const map: Record<string, string> = {
      PENDING: '待派单',
      ASSIGNED: '待接单',
      IN_PROGRESS: '维修中',
      COMPLETED: '待复核',
      CLOSED: '已关闭'
    }
    return map[activeOrder.value.status] || activeOrder.value.status
  }
  if (activeAlert.value && activeAlert.value.status !== 'CLOSED') return '待确认告警'
  return '运行正常 · 暂无工单'
})

const handoffActionLabel = computed(() => {
  if (!activeOrder.value && activeAlert.value && activeAlert.value.status !== 'CLOSED') return '确认告警并分派维修单'
  if (!activeOrder.value) return ''
  if (activeOrder.value.status === 'PENDING') return '指派维修人员'
  if (activeOrder.value.status === 'ASSIGNED') return '接单并开始维修'
  if (activeOrder.value.status === 'IN_PROGRESS') return '提交完工记录'
  if (activeOrder.value.status === 'COMPLETED') return '复核并关闭工单'
  return ''
})

const canAdvanceHandoff = computed(() => {
  if (!activeOrder.value && activeAlert.value && activeAlert.value.status !== 'CLOSED') {
    return auth.hasAnyRole('ADMIN', 'ENGINEER') && selectedTechnicianId.value !== null
  }
  if (!activeOrder.value) return false
  if (activeOrder.value.status === 'PENDING' || activeOrder.value.status === 'COMPLETED') {
    if (activeOrder.value.status === 'PENDING') {
      return auth.hasAnyRole('ADMIN', 'ENGINEER') && selectedTechnicianId.value !== null
    }
    return auth.hasAnyRole('ADMIN', 'ENGINEER')
  }
  if (activeOrder.value.status === 'ASSIGNED' || activeOrder.value.status === 'IN_PROGRESS') {
    return auth.hasAnyRole('ADMIN', 'ENGINEER', 'TECHNICIAN')
  }
  return false
})

const handoffHint = computed(() => {
  if (!activeOrder.value && (!activeAlert.value || activeAlert.value.status === 'CLOSED')) {
    return '当前电机无活跃告警工单，可点击右上角「注入过热故障（真实入库）」启动完整端到端演示。'
  }
  if (!canAdvanceHandoff.value) {
    return `当前身份（${currentRoleLabel.value}）无权执行下一步操作，后端 RBAC 将拒绝越权请求；请切换对应角色演示。`
  }
  if (!activeOrder.value) {
    return technicians.value.length > 0
      ? '设备工程师核对持续高温证据后，选择维修员并分派处理。'
      : '当前没有可用维修员，初始化维修员账号后才能分派工单。'
  }
  if (activeOrder.value.status === 'ASSIGNED') return '维修人员点击接单开始现场作业，设备状态将同步转为 MAINTENANCE。'
  if (activeOrder.value.status === 'IN_PROGRESS') return '请填写故障根因、处理步骤与备件后提交完工，系统将自动计算 MTTR 修复时长。'
  if (activeOrder.value.status === 'COMPLETED') return '设备工程师核对维修记录及降温读数后验收关闭，关联告警自动同步关闭。'
  return '本次故障闭环已完成并归档至数据库与审计日志。'
})

const combinedTimeline = computed(() => {
  const items: { time: string; text: string }[] = []
  if (activeAlert.value) {
    items.push({
      time: shortTime(activeAlert.value.triggeredAt),
      text: `[告警触发] ${activeAlert.value.alertNo} · ${activeAlert.value.triggerReason}`
    })
  }
  for (const h of orderHistory.value) {
    items.push({
      time: shortTime(h.createdAt),
      text: `[工单流转] ${h.fromStatus} → ${h.toStatus} · ${h.remark || ''}`
    })
  }
  return items
})

function formatTime(t?: string) {
  if (!t) return '--'
  return t.replace('T', ' ').slice(0, 19)
}

function shortTime(t?: string) {
  if (!t) return '--:--'
  const s = t.replace('T', ' ')
  return s.length >= 19 ? s.slice(11, 19) : s
}

function riskColor(level?: string) {
  if (level === 'HIGH') return '#b63126'
  if (level === 'MEDIUM') return '#d97706'
  return '#15803d'
}

async function loadSelectedDeviceDetails() {
  const dev = selectedDevice.value
  if (!dev) return
  const [mRes, tRes, pRes] = await Promise.all([
    deviceApi.latestMetrics(dev.id),
    deviceApi.telemetry(dev.id, { metricCode: 'temperature', limit: 60 }),
    predictionApi.list(dev.id)
  ])
  latestMetrics.value = mRes.data
  tempHistory.value = tRes.data
  predictions.value = pRes.data
  if (!replayMode.value) {
    cursorIndex.value = Math.max(0, tempHistory.value.length - 1)
  }
  if (activeOrder.value) {
    if (activeOrder.value.assigneeId) {
      selectedTechnicianId.value = activeOrder.value.assigneeId
    }
    const hRes = await maintenanceApi.history(activeOrder.value.id)
    orderHistory.value = hRes.data
  } else {
    orderHistory.value = []
  }
}

async function refreshAll() {
  const [dRes, aRes, oRes, sRes] = await Promise.all([
    deviceApi.page({ page: 1, size: 50 }),
    alertApi.pageAlerts({ page: 1, size: 50 }),
    maintenanceApi.page({ page: 1, size: 50 }),
    deviceApi.stats()
  ])
  devices.value = dRes.data.records
  alerts.value = aRes.data.records
  orders.value = oRes.data.records
  stats.value = sRes.data
  if (!devices.value.some((d) => d.deviceCode === selectedCode.value) && devices.value.length > 0) {
    selectedCode.value = devices.value[0].deviceCode
  }
  await loadSelectedDeviceDetails()
}

function selectMotor(code: string) {
  selectedCode.value = code
  exitReplayToLive()
  loadSelectedDeviceDetails()
}

async function triggerScenario(scenario: string) {
  const dev = selectedDevice.value
  if (!dev) return
  busyAction.value = true
  try {
    await simulatorApi.runScenario(scenario, dev.id)
    exitReplayToLive()
    await refreshAll()
    ElMessage.success(scenario === 'FAULT_SPIKE'
      ? `已向 ${dev.deviceCode} 注入真实过热遥测序列并触发告警判定`
      : `已向 ${dev.deviceCode} 注入维修后降温遥测序列`)
  } finally {
    busyAction.value = false
  }
}

async function reevaluateSelected() {
  if (!selectedDevice.value) return
  await predictionApi.evaluate(selectedDevice.value.id, 15)
  ElMessage.success('已按最新滑动窗口重新计算预测风险分')
  await loadSelectedDeviceDetails()
}

async function executeHandoffStep() {
  busyAction.value = true
  try {
    if (!activeOrder.value && activeAlert.value && activeAlert.value.status !== 'CLOSED') {
      if (selectedTechnicianId.value === null) {
        ElMessage.warning('请先选择维修人员')
        return
      }
      await alertApi.convertToOrder(activeAlert.value.id, {
        assigneeId: selectedTechnicianId.value,
        remark: `工程师确认 ${activeAlert.value.alertNo} 并分派维修单`
      })
      ElMessage.success('已确认告警并生成真实维修工单')
    } else if (activeOrder.value) {
      const st = activeOrder.value.status
      if (st === 'PENDING') {
        if (selectedTechnicianId.value === null) {
          ElMessage.warning('请先选择维修人员')
          return
        }
        await maintenanceApi.updateStatus(activeOrder.value.id, { targetStatus: 'ASSIGNED', assigneeId: selectedTechnicianId.value, remark: '指派维修人员' })
      } else if (st === 'ASSIGNED') {
        await maintenanceApi.updateStatus(activeOrder.value.id, { targetStatus: 'IN_PROGRESS', remark: '维修人员接单开始维修' })
      } else if (st === 'IN_PROGRESS') {
        await maintenanceApi.updateStatus(activeOrder.value.id, {
          targetStatus: 'COMPLETED',
          faultReason: repairForm.faultReason,
          resolutionSteps: repairForm.resolutionSteps,
          spareParts: repairForm.spareParts,
          remark: '现场维修完工并提交复测记录'
        })
      } else if (st === 'COMPLETED') {
        await maintenanceApi.updateStatus(activeOrder.value.id, { targetStatus: 'CLOSED', remark: '工程师复核降温记录后关闭工单' })
      }
      ElMessage.success('工单状态已写入数据库与流转履历')
    }
    await refreshAll()
  } finally {
    busyAction.value = false
  }
}

function switchAccount() {
  auth.logout()
  router.push('/login')
}

function stopReplayTimer() {
  if (replayTimer) {
    clearInterval(replayTimer)
    replayTimer = null
  }
  isReplaying.value = false
}

function exitReplayToLive() {
  stopReplayTimer()
  replayMode.value = false
  cursorIndex.value = Math.max(0, tempHistory.value.length - 1)
}

function toggleReplay() {
  if (tempHistory.value.length === 0) return
  if (isReplaying.value) {
    stopReplayTimer()
    return
  }
  replayMode.value = true
  if (cursorIndex.value >= tempHistory.value.length - 1) {
    cursorIndex.value = 0
  }
  isReplaying.value = true
  replayTimer = window.setInterval(() => {
    if (cursorIndex.value >= tempHistory.value.length - 1) {
      stopReplayTimer()
      return
    }
    cursorIndex.value++
  }, 180)
}

function onScrub() {
  stopReplayTimer()
  replayMode.value = true
}

function scrubFromPointer(e: PointerEvent) {
  if (!plotRef.value || tempHistory.value.length < 2) return
  const rect = plotRef.value.getBoundingClientRect()
  const svgX = ((e.clientX - rect.left) / rect.width) * 700
  const ratio = Math.max(0, Math.min(1, (svgX - 48) / 632))
  stopReplayTimer()
  replayMode.value = true
  cursorIndex.value = Math.round(ratio * (tempHistory.value.length - 1))
}

function startPlotScrub(e: PointerEvent) {
  plotRef.value?.setPointerCapture(e.pointerId)
  scrubFromPointer(e)
}

function movePlotScrub(e: PointerEvent) {
  if (plotRef.value?.hasPointerCapture(e.pointerId)) {
    scrubFromPointer(e)
  }
}

function connectWs() {
  const token = localStorage.getItem('iiot_token') || ''
  if (!token) {
    wsConnected.value = false
    return
  }
  const proto = window.location.protocol === 'https:' ? 'wss' : 'ws'
  ws = new WebSocket(`${proto}://${window.location.host}/ws/telemetry?token=${encodeURIComponent(token)}`)
  ws.onopen = () => { wsConnected.value = true }
  ws.onclose = () => { wsConnected.value = false }
  ws.onmessage = (ev) => {
    try {
      const msg = JSON.parse(ev.data)
      if (msg.type === 'TELEMETRY') {
        const p = msg.payload
        stats.value.acceptedCount = (stats.value.acceptedCount || 0) + 1
        if (p.deviceCode === selectedCode.value) {
          const idx = latestMetrics.value.findIndex((m) => m.metricCode === p.metricCode)
          if (idx >= 0) latestMetrics.value[idx] = { ...latestMetrics.value[idx], ...p }
          if (p.metricCode === 'temperature') {
            tempHistory.value.push({
              metricValue: p.value,
              collectedAt: p.collectedAt,
              receivedAt: p.receivedAt,
              ingestDelayMs: p.ingestDelayMs ?? 0,
              isOutOfOrder: 0
            })
            if (tempHistory.value.length > 60) tempHistory.value.shift()
            if (!replayMode.value) cursorIndex.value = tempHistory.value.length - 1
          }
        }
      } else if (msg.type === 'ALERT') {
        const a = msg.payload
        ElNotification({
          title: `机衡告警 [${a.severity}] ${a.deviceCode}`,
          message: a.triggerReason,
          type: a.severity === 'CRITICAL' ? 'error' : 'warning',
          duration: 4500
        })
        refreshAll()
      } else if (msg.type === 'DEVICE_STATUS') {
        refreshAll()
      }
    } catch {
      // ignore
    }
  }
}

onMounted(async () => {
  await Promise.all([refreshAll(), loadTechnicians()])
  connectWs()
})

onUnmounted(() => {
  stopReplayTimer()
  ws?.close()
})
</script>

<style scoped>
.jiheng-sheet {
  --ice: #184cb0;
  --hot: #b63126;
  --soft: #4b5a70;
  --edge: #afb8c3;
  --shade: #fffcf4;

  background-color: #f4f1e8;
  background-image:
    linear-gradient(90deg, #203f7810 1px, transparent 1px),
    linear-gradient(#203f780c 1px, transparent 1px);
  background-size: 32px 32px;
  color: #142c55;
  border: 1px solid #d5cfc0;
  border-radius: 6px;
  padding: 20px 26px 24px;
  min-height: calc(100vh - 44px);
}

.jh-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  border-bottom: 2px solid #213c68;
  padding-bottom: 12px;
  flex-wrap: wrap;
}

.jh-brand {
  display: flex;
  align-items: center;
  gap: 8px;
}

.jh-brand strong {
  font-size: 20px;
  letter-spacing: 0.1em;
}

.brandmark {
  display: inline-grid;
  place-items: center;
  background: #1c4ca8;
  color: #fff;
  width: 32px;
  height: 32px;
  font: 900 22px Consolas, monospace;
  font-style: normal;
}

.jh-tag {
  font-size: 12px;
  color: var(--soft);
  padding: 2px 8px;
  border: 1px solid #c9d2de;
  background: #fffcf4;
}

.jh-tabs {
  display: flex;
  gap: 6px;
}

.jh-tab {
  border: 0;
  background: transparent;
  color: var(--soft);
  font-size: 15px;
  font-weight: 600;
  padding: 8px 14px;
  border-bottom: 3px solid transparent;
  cursor: pointer;
  transition: all 0.18s;
}

.jh-tab:hover {
  background: #e6eefb;
  color: var(--ice);
}

.jh-tab.active {
  color: var(--ice);
  border-bottom-color: var(--ice);
  background: #e6eefb;
}

.jh-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.ws-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #92400e;
  background: #fef3c7;
  border: 1px solid #fcd34d;
  padding: 3px 9px;
}

.ws-pill.live {
  color: #065f46;
  background: #d1fae5;
  border-color: #6ee7b7;
}

.ws-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
}

.jh-clock {
  font: 700 20px Consolas, monospace;
  color: var(--ice);
  padding: 3px 9px;
  border: 1px solid #919fb5;
  background: var(--shade);
}

.jh-headline {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin: 18px 0 14px;
  gap: 12px;
  flex-wrap: wrap;
}

.eyeline {
  font: 13px Consolas, "Microsoft YaHei", sans-serif;
  color: var(--soft);
  letter-spacing: 0.05em;
}

.jh-headline h1 {
  margin: 2px 0 0;
  font-size: clamp(26px, 2.6vw, 38px);
  font-weight: 850;
  letter-spacing: -0.04em;
}

.jh-quick-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.jh-btn {
  border: 1px solid #98a5b8;
  background: #fffdf5;
  color: #18325b;
  border-radius: 2px;
  padding: 7px 13px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.15s, transform 0.12s;
}

.jh-btn:hover:not(:disabled) {
  background: #e8ecf2;
}

.jh-btn:active:not(:disabled) {
  transform: scale(0.97);
}

.jh-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.jh-btn.primary {
  background: #194bab;
  color: #fff;
  border-color: transparent;
}

.jh-btn.primary:hover:not(:disabled) {
  background: #123779;
}

.jh-btn.danger {
  background: #b63126;
  color: #fff;
  border-color: transparent;
}

.jh-btn.danger:hover:not(:disabled) {
  background: #8f231a;
}

.jh-deck {
  display: grid;
  grid-template-columns: minmax(0, 2.08fr) minmax(275px, 0.92fr);
  gap: 14px;
}

@media (max-width: 1050px) {
  .jh-deck, .jh-work-grid {
    grid-template-columns: 1fr !important;
  }
}

.jh-panel {
  border: 1px solid var(--edge);
  border-radius: 2px;
  background: var(--shade);
  box-shadow: 2px 3px 0 #18355b12;
  min-width: 0;
}

.jh-scene {
  position: relative;
  overflow: hidden;
  color: #fff;
  background-color: #1c4799;
  background-image:
    linear-gradient(90deg, #daeaff12 1px, transparent 1px),
    linear-gradient(#daeaff12 1px, transparent 1px),
    linear-gradient(125deg, #244e9c, #16418c);
  background-size: 18px 18px, 18px 18px, auto;
}

.jh-scene::before {
  content: "";
  position: absolute;
  left: 0;
  top: 58px;
  width: 8px;
  bottom: 42px;
  background: repeating-linear-gradient(to bottom, #ccdefd 0 1px, transparent 1px 12px);
  pointer-events: none;
}

.jh-brow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 20px;
  background: #173f89;
  border-bottom: 1px solid #9bb9e3;
}

.jh-brow.light {
  background: transparent;
  color: #142c55;
  border-bottom: 1px solid var(--edge);
}

.jh-brow h2 {
  margin: 0;
  font-size: 19px;
}

.mono-tag {
  font: 13px Consolas, monospace;
  color: #e7f3ff;
}

.jh-map {
  width: 100%;
  display: block;
  height: clamp(300px, 38vh, 420px);
}

.jh-scenefoot {
  display: flex;
  gap: 16px;
  align-items: center;
  padding: 10px 20px;
  background: #173f89;
  border-top: 1px solid #789cce;
  color: #e0edff;
  font-size: 12px;
  flex-wrap: wrap;
}

.dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #a4fffb;
  margin-right: 6px;
}

.dot.amber {
  background: #ff7055;
}

.motor {
  cursor: pointer;
  outline: none;
}

.motor:hover {
  filter: brightness(1.22);
}

.motor.offline {
  opacity: 0.55;
}

.pick {
  stroke: #a4fffb;
  stroke-width: 4;
  fill: none;
  opacity: 0;
}

.chosen .pick,
.motor:focus-visible .pick {
  opacity: 1;
}

.idplate {
  font: 700 15px Consolas, monospace;
  fill: #fff;
  text-anchor: middle;
  paint-order: stroke;
  stroke: #122d54;
  stroke-width: 5px;
  pointer-events: none;
}

.alerted .idplate {
  fill: #fff2b9;
}

.alerted .motor-body {
  filter: drop-shadow(0 0 5px coral);
}

.hotFx {
  opacity: 0;
  transition: opacity 0.45s;
}

.alerted .hotFx {
  opacity: 1;
}

.ripple {
  fill: none;
  stroke: #ff5844;
  stroke-width: 2.5;
  animation: jh-wave 2.3s ease-out infinite;
}

.ripple.second {
  animation-delay: -1.15s;
}

.flow {
  stroke-dasharray: 15 100;
  animation: jh-flow 3s linear infinite;
}

.orbit {
  animation: jh-orbit 11s linear infinite;
  filter: drop-shadow(0 0 3px #ff4b3680);
}

.orbit.back {
  animation-direction: reverse;
  animation-duration: 17s;
}

@keyframes jh-flow {
  to { stroke-dashoffset: -115; }
}

@keyframes jh-wave {
  0% { transform: scale(0.68); opacity: 0.95; }
  100% { transform: scale(1.45); opacity: 0; }
}

@keyframes jh-orbit {
  to { transform: rotate(360deg); }
}

.jh-info {
  padding: 18px 20px;
  border-top: 4px solid var(--ice);
}

.jh-info.warn {
  border-top-color: var(--hot);
}

.jh-split {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 0;
  border-top: 1px solid var(--edge);
}

.jh-split h2 {
  margin: 0;
  font-size: 19px;
}

.jh-flag {
  color: var(--ice);
  font-weight: 700;
  font-size: 13px;
}

.warn .jh-flag {
  color: var(--hot);
  background: #fae4dc;
  border: 1px solid #e2aa98;
  padding: 2px 8px;
}

.jh-read {
  font: 700 clamp(44px, 4.4vw, 72px)/1.12 Consolas, monospace;
  letter-spacing: -0.05em;
  margin: 8px 0 4px;
  color: #142c55;
}

.warn .jh-read {
  color: #a92922;
}

.jh-read small {
  font-size: 22px;
  letter-spacing: 0;
}

.jh-spark {
  width: 100%;
  height: 42px;
  margin: 4px 0 8px;
}

.jh-brief {
  min-height: 36px;
  color: var(--soft);
  font-size: 13px;
  margin: 0 0 8px;
  line-height: 1.5;
}

.jh-console {
  margin-top: 14px;
  padding: 14px 20px;
  border-top: 2px solid #1d437f;
}

.jh-playbar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.jh-playbar input[type="range"] {
  flex: 1;
  min-width: 140px;
  accent-color: var(--ice);
  cursor: pointer;
}

.jh-console-foot {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 12px;
  color: var(--soft);
  flex-wrap: wrap;
  gap: 8px;
}

.jh-plot {
  width: 100%;
  max-height: 300px;
  display: block;
  cursor: crosshair;
  touch-action: none;
}

.jh-plot text {
  font: 12px Consolas, monospace;
  fill: #384b68;
}

.jh-proof-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 20px 0;
  border-top: 1px solid var(--edge);
  font-size: 13px;
  gap: 12px;
  flex-wrap: wrap;
}

.factor-pills {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 10px;
}

.f-pill {
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  padding: 10px 12px;
  font-size: 13px;
}

.jh-work-grid {
  display: grid;
  grid-template-columns: minmax(320px, 1fr) 1.25fr;
  gap: 14px;
}

.jh-work-card {
  padding: 20px 24px;
  border-left: 5px double #315691;
}

.role-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: #eef4fc;
  border: 1px solid #c5d6f0;
  padding: 8px 12px;
  font-size: 13px;
  margin: 10px 0;
}

.jh-ticket-stage {
  font: 700 clamp(28px, 3.2vw, 44px) Consolas, "Microsoft YaHei", sans-serif;
  margin: 8px 0;
  color: #142c55;
}

.jh-rail {
  display: flex;
  gap: 5px;
  margin: 14px 0 16px;
}

.jh-rail i {
  height: 7px;
  flex: 1;
  border-radius: 3px;
  background: #dae0e9;
}

.jh-rail i.on {
  background: #2050aa;
}

.meta-lines {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 13px;
  color: #334155;
}

.repair-form {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 12px;
}

.technician-picker {
  padding: 10px 12px;
  border: 1px solid #c5d6f0;
  background: #eef4fc;
}

.picker-hint {
  color: #9a3412;
  font-size: 12px;
}

.repair-form label {
  font-size: 12px;
  font-weight: 600;
  color: #334155;
}

.jh-input {
  display: block;
  width: 100%;
  margin-top: 4px;
  padding: 8px 10px;
  border: 1px solid var(--edge);
  background: #fffef9;
  color: #142c55;
  font-size: 13px;
}

.jh-hist {
  list-style: none;
  padding: 0;
  margin: 0;
}

.jh-hist li {
  border-top: 1px solid var(--edge);
  padding: 10px 0;
  display: flex;
  gap: 14px;
  font-size: 13px;
}
</style>
