<template>
	<div class="logs">
		<header>
			<div>
				<h2>操作日志</h2>
				<p>记录远程 MCP 会话中的工具调用。仅展示脱敏摘要，不保存正文、令牌或原始参数。</p>
			</div>
			<el-button size="small" icon="el-icon-refresh" :loading="loading" @click="load">刷新</el-button>
		</header>
		<el-form inline size="small" @submit.native.prevent="search">
			<el-form-item>
				<el-input v-model.trim="client" placeholder="应用名称或客户端 ID" clearable maxlength="255" @clear="search"/>
			</el-form-item>
			<el-form-item>
				<el-select v-model="tool" clearable filterable placeholder="全部工具" @change="search">
					<el-option v-for="t in tools" :key="t.toolName" :label="t.displayName" :value="t.toolName"/>
					<el-option label="未登记工具" value="unknown"/>
				</el-select>
			</el-form-item>
			<el-form-item>
				<el-select v-model="result" clearable placeholder="全部结果" @change="search">
					<el-option v-for="(item,key) in states" :key="key" :label="item.label" :value="key"/>
				</el-select>
			</el-form-item>
			<el-form-item>
				<el-date-picker v-model="range" type="datetimerange" start-placeholder="开始时间" end-placeholder="结束时间"
					:default-time="['00:00:00','23:59:59']" @change="search"/>
			</el-form-item>
			<el-form-item>
				<el-button type="primary" native-type="submit">查询</el-button>
				<el-button @click="reset">重置</el-button>
			</el-form-item>
		</el-form>
		<el-table :data="rows" v-loading="loading" row-key="id" :empty-text="failed ? '加载失败，请刷新重试' : '暂无匹配的调用记录'">
			<el-table-column label="调用时间" width="175">
				<template v-slot="{row}">{{ row.createTime | dateFormat }}</template>
			</el-table-column>
			<el-table-column label="应用 / 授权编号" min-width="145">
				<template v-slot="{row}">{{ row.clientName || row.clientId || '未知应用' }} <small>#{{ row.authorizationId }}</small></template>
			</el-table-column>
			<el-table-column label="工具" min-width="155">
				<template v-slot="{row}">{{ names[row.toolName] || row.toolName }}<br><code>{{ row.toolName }}</code></template>
			</el-table-column>
			<el-table-column label="目标 ID" width="95">
				<template v-slot="{row}">{{ row.targetId || '—' }}</template>
			</el-table-column>
			<el-table-column label="结果" width="110">
				<template v-slot="{row}">
					<el-tag size="small" :type="states[row.result].type">{{ states[row.result].label }}</el-tag>
				</template>
			</el-table-column>
			<el-table-column label="耗时" width="100">
				<template v-slot="{row}">{{ row.duration }} ms</template>
			</el-table-column>
			<el-table-column prop="summary" label="执行摘要" min-width="160"/>
			<el-table-column label="操作" width="80" fixed="right">
				<template v-slot="{row}"><el-button type="text" @click="detail = row">详情</el-button></template>
			</el-table-column>
		</el-table>
		<el-pagination background :current-page="page" :page-size="size" :page-sizes="[10,20,50,100]" :total="total"
			layout="total, sizes, prev, pager, next" @current-change="go" @size-change="resize"/>
		<el-dialog title="调用详情" :visible="!!detail" width="min(560px, 94vw)" @close="detail = null">
			<dl v-if="detail">
				<dt>请求 ID</dt><dd>{{ detail.requestId }}</dd>
				<dt>调用时间</dt><dd>{{ detail.createTime | dateFormat }}</dd>
				<dt>应用名称</dt><dd>{{ detail.clientName || '—' }}</dd>
				<dt>客户端 ID</dt><dd>{{ detail.clientId }}</dd>
				<dt>授权编号</dt><dd>{{ detail.authorizationId }}</dd>
				<dt>用户 ID</dt><dd>{{ detail.userId }}</dd>
				<dt>调用工具</dt><dd>{{ detail.toolName }}</dd>
				<dt>目标 ID</dt><dd>{{ detail.targetId || '—' }}</dd>
				<dt>耗时</dt><dd>{{ detail.duration }} ms</dd>
				<dt>执行结果</dt><dd>{{ states[detail.result].label }} · {{ detail.summary }}</dd>
				<dt>错误码</dt><dd>{{ detail.errorCode || '—' }}</dd>
			</dl>
		</el-dialog>
	</div>
</template>

<script>
import {listLogs, listTools} from '@/api/mcp'

export default {
	name: 'McpLogs',
	data() {
		return {
			client: '', tool: '', result: '', range: null, tools: [], rows: [], detail: null,
			page: 1, size: 10, total: 0, loading: false, failed: false, sequence: 0,
			states: {
				SUCCESS: {label: '成功', type: 'success'}, FAILED: {label: '失败', type: 'danger'},
				DENIED: {label: '已拒绝', type: 'warning'}, CONFLICT: {label: '版本冲突', type: 'warning'},
				UNKNOWN: {label: '结果未知', type: 'info'}
			}
		}
	},
	computed: {
		names() {
			const names = {unknown: '未登记工具'}
			this.tools.forEach(t => { names[t.toolName] = t.displayName })
			return names
		}
	},
	created() {
		this.load()
		listTools().then(({data}) => { this.tools = data }).catch(() => this.$message.warning('工具列表加载失败'))
	},
	methods: {
		reset() {
			this.client = this.tool = this.result = ''
			this.range = null
			this.search()
		},
		resize(size) { this.size = size; this.search() },
		search() { this.go(1) },
		go(page) { this.page = page; this.load() },
		async load() {
			// 连续切换筛选条件时，只允许最后一次请求更新页面。
			const seq = ++this.sequence
			const params = {client: this.client, tool: this.tool, result: this.result, pageNum: this.page, pageSize: this.size}
			if (this.range) {
				params.start = this.range[0].getTime()
				params.end = this.range[1].getTime() + 1000
			}
			this.loading = true
			try {
				const {data} = await listLogs(params)
				if (seq !== this.sequence) return
				this.rows = data.list
				this.total = data.total
				this.failed = false
			} catch (e) {
				if (seq !== this.sequence) return
				this.rows = []
				this.total = 0
				this.failed = true
			} finally {
				if (seq === this.sequence) this.loading = false
			}
		}
	}
}
</script>

<style scoped>
header { display: flex; align-items: center; justify-content: space-between; }
p, code, small, dt { color: #606266; }
.el-select { width: 165px; }
.el-pagination { margin-top: 20px; overflow: auto; }
dl { display: grid; grid-template-columns: 100px 1fr; gap: 14px; }
dd { margin: 0; overflow-wrap: anywhere; }
</style>
