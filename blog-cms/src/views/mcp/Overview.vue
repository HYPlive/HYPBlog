<template>
	<div class="overview" v-loading="loading">
		<header>
			<h2>MCP 概览</h2>
			<div class="controls">
				<el-radio-group size="small" v-model="days" @change="load">
					<el-radio-button :label="7">近 7 天</el-radio-button>
					<el-radio-button :label="30">近 30 天</el-radio-button>
				</el-radio-group>
				<el-button icon="el-icon-refresh" size="small" @click="load">刷新</el-button>
			</div>
		</header>
		<el-alert v-if="failed" title="概览加载失败，请刷新重试" type="error" :closable="false"/>
		<template v-if="stats">
			<div class="cards">
				<section>
					<span>今日调用</span><strong>{{ today.calls }}</strong>
					<small>新建草稿 {{ today.drafts }} · 发布文章 {{ today.published }}</small>
				</section>
				<section>
					<span>近 {{ days }} 天成功率</span><strong>{{ rate }}</strong>
					<small>成功 {{ successes }} 次，共调用 {{ calls }} 次</small>
				</section>
				<section>
					<span>有效授权</span><strong>{{ stats.activeGrants }}</strong>
					<router-link to="/mcp/authorizations">管理授权应用 <i class="el-icon-arrow-right"/></router-link>
				</section>
				<section>
					<span>已启用工具</span><strong>{{ stats.tools.enabled }} <small>/ {{ stats.tools.total }}</small></strong>
					<router-link to="/mcp/tools">管理工具 <i class="el-icon-arrow-right"/></router-link>
				</section>
			</div>
			<div class="middle">
				<section>
					<h3>调用趋势</h3>
					<div ref="chart" class="chart" role="img" :aria-label="'近' + days + '天调用' + calls + '次，成功' + successes + '次'"/>
				</section>
				<section>
					<div class="heading">
						<h3>调用排行</h3>
						<el-radio-group size="mini" v-model="ranking">
							<el-radio-button label="toolRanking">工具</el-radio-button>
							<el-radio-button label="grantRanking">应用</el-radio-button>
						</el-radio-group>
					</div>
					<div v-for="item in ranks" :key="item.toolName || item.grantId" class="rank">
						<div class="heading">
							<span>{{ item.toolName ? item.displayName || item.toolName : (item.clientName || '未知应用') + ' #' + item.grantId }}</span>
							<b>{{ item.calls }} 次</b>
						</div>
						<el-progress :percentage="100 * item.calls / ranks[0].calls" :show-text="false" color="#387bd8"/>
					</div>
					<p v-if="!ranks.length">所选时段暂无调用</p>
				</section>
			</div>
			<section>
				<div class="heading">
					<h3>最近异常与拒绝</h3>
					<router-link to="/mcp/logs">查看操作日志 <i class="el-icon-arrow-right"/></router-link>
				</div>
				<el-table :data="stats.recentIssues" empty-text="所选时段暂无异常或拒绝记录">
					<el-table-column label="时间" width="178">
						<template v-slot="{row}">{{ row.createTime | dateFormat }}</template>
					</el-table-column>
					<el-table-column label="应用 / 授权编号" min-width="150">
						<template v-slot="{row}">{{ row.clientName || '未知应用' }} #{{ row.grantId }}</template>
					</el-table-column>
					<el-table-column prop="toolName" label="工具" min-width="145"/>
					<el-table-column label="结果" width="112">
						<template v-slot="{row}">
							<el-tag size="small" :type="row.result === 'FAILED' ? 'danger' : 'warning'">{{ labels[row.result] }}</el-tag>
						</template>
					</el-table-column>
					<el-table-column label="原因" prop="summary" min-width="210"/>
				</el-table>
			</section>
		</template>
	</div>
</template>

<script>
import echarts from 'echarts'
import {getMcpOverview} from '@/api/mcp'

export default {
	name: 'McpOverview',
	data() {
		return {
			days: 7, stats: null, loading: false, failed: false, ranking: 'toolRanking',
			labels: {FAILED: '失败', DENIED: '已拒绝', CONFLICT: '版本冲突', UNKNOWN: '结果未知'}
		}
	},
	computed: {
		today() { return this.stats.trend[this.stats.trend.length - 1] },
		ranks() { return this.stats[this.ranking] },
		calls() { return this.stats.trend.reduce((sum, d) => sum + d.calls, 0) },
		successes() { return this.stats.trend.reduce((sum, d) => sum + d.successes, 0) },
		// 按总调用次数加权，避免在低流量日期放大单次失败的影响。
		rate() { return this.calls ? (100 * this.successes / this.calls).toFixed(1) + '%' : '—' }
	},
	mounted() {
		this.load()
	},
	beforeDestroy() {
		this.disposeChart()
	},
	methods: {
		async load() {
			if (this.loading) return
			this.loading = true
			this.failed = false
			try {
				const {data} = await getMcpOverview(this.days)
				this.stats = data
				await this.$nextTick()
				if (this.$refs.chart) this.draw()
			} catch {
				this.disposeChart()
				this.stats = null
				this.failed = true
			} finally {
				this.loading = false
			}
		},
		disposeChart() {
			if (this.observer) this.observer.disconnect()
			if (this.chart) this.chart.dispose()
			this.chart = null
		},
		draw() {
			if (!this.chart) {
				this.chart = echarts.init(this.$refs.chart)
				// 侧栏折叠也会改变容器宽度，离开页面时同时释放监听和图表。
				this.observer = new ResizeObserver(() => { if (this.chart) this.chart.resize() })
				this.observer.observe(this.$refs.chart)
			}
			const trend = this.stats.trend
			this.chart.setOption({
				color: ['#387bd8', '#db8033'],
				tooltip: {trigger: 'axis', axisPointer: {type: 'shadow'}},
				legend: {right: 0, data: ['成功', '未成功']},
				grid: {top: 48, bottom: 10, left: 6, right: 8, containLabel: true},
				xAxis: {type: 'category', data: trend.map(d => d.date.slice(5)), axisTick: {show: false}},
				yAxis: {type: 'value', minInterval: 1, min: 0, max: this.calls ? null : 1,
					axisLine: {show: false}, axisTick: {show: false}, splitLine: {lineStyle: {color: '#eef1f6'}}},
				series: [
					{name: '成功', type: 'bar', stack: 'calls', barMaxWidth: 36, data: trend.map(d => d.successes)},
					{name: '未成功', type: 'bar', stack: 'calls', data: trend.map(d => d.calls - d.successes)}
				]
			}, true)
		}
	}
}
</script>

<style scoped>
.overview { min-height: 240px; color: #243449; }
header, .heading, .controls { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
header { flex-wrap: wrap; margin-bottom: 20px; }
h2, h3 { margin: 0; font-size: 20px; }
h3 { font-size: 16px; }
.cards, .middle { display: grid; gap: 16px; margin-bottom: 16px; }
.cards { grid-template-columns: repeat(4, 1fr); }
.middle { grid-template-columns: 2fr 1fr; }
section { background: white; min-width: 0; padding: 20px; border: 1px solid #e5eaf1; border-radius: 8px; }
strong { display: block; font-size: 30px; margin: 12px 0; font-variant-numeric: tabular-nums; }
small, p, .cards span { color: #606e81; font-size: 14px; }
a { color: #2867b8; font-size: 14px; }
.chart { height: 284px; }
.rank { margin-top: 18px; font-size: 14px; }
.rank .heading { margin-bottom: 8px; }
.rank span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.rank b { flex-shrink: 0; }
.el-table { margin-top: 14px; }
@media (max-width: 1100px) {
	.cards { grid-template-columns: repeat(2, 1fr); }
	.middle { grid-template-columns: 1fr; }
}
@media (max-width: 540px) {
	.cards { grid-template-columns: 1fr; }
	.controls { flex-wrap: wrap; }
}
</style>
