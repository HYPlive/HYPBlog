<template>
	<el-card shadow="never">
		<h3>工具管理 <small>已启用 {{ enabledCount }} / {{ registeredCount }} · 已下线 {{ tools.length - registeredCount }}</small></h3>
		<p>远程 MCP 服务启动时自动同步工具。新工具和重新上线的工具默认禁用，开关影响所有关联应用。</p>
		<div class="filters">
			<el-input v-model.trim="keyword" clearable placeholder="搜索工具名称或标识" prefix-icon="el-icon-search"/>
			<el-select v-model="risk" clearable placeholder="全部风险等级">
				<el-option v-for="(label,key) in levels" :key="key" :value="key" :label="label"/>
			</el-select>
			<el-select v-model="status" clearable placeholder="全部状态">
				<el-option label="已启用" value="on"/>
				<el-option label="已禁用" value="off"/>
				<el-option label="已下线" value="offline"/>
			</el-select>
			<el-button icon="el-icon-refresh" :disabled="busy" @click="refresh">刷新</el-button>
		</div>
		<el-alert v-if="failed" title="无法确认当前状态，请刷新后再操作" type="error" :closable="false"/>
		<el-table :data="filtered" v-loading="loading" row-key="id" empty-text="暂无匹配工具">
			<el-table-column label="工具" min-width="180">
				<template slot-scope="{row}"><strong>{{ row.displayName }}</strong><br><code>{{ row.toolName }}</code></template>
			</el-table-column>
			<el-table-column prop="description" label="功能说明" min-width="200"/>
			<el-table-column label="所需权限" min-width="170">
				<template slot-scope="{row}">{{ scopeText(row.requiredScopes) }}</template>
			</el-table-column>
			<el-table-column label="风险等级" width="100">
				<template slot-scope="{row}">
					<el-tag :type="row.riskLevel === 'HIGH' ? 'danger' : row.riskLevel === 'WRITE' ? 'warning' : 'info'">
						{{ levels[row.riskLevel] || row.riskLevel }}
					</el-tag>
				</template>
			</el-table-column>
			<el-table-column label="更新时间" width="170">
				<template slot-scope="{row}">{{ row.updateTime | dateFormat }}</template>
			</el-table-column>
			<el-table-column label="状态" width="120" fixed="right">
				<template slot-scope="{row}">
					<el-tag v-if="!row.registered" type="info" size="small">已下线</el-tag>
					<template v-else>
						<el-switch :value="row.enabled" :disabled="busy || failed" @change="change(row, $event)"/>
						{{ row.enabled ? '已启用' : '已禁用' }}
					</template>
				</template>
			</el-table-column>
		</el-table>
	</el-card>
</template>

<script>
import {listTools, setToolEnabled} from '@/api/mcp'

export default {
	name: 'McpTools',
	data() {
		return {
			tools: [], keyword: '', risk: '', status: '',
			levels: {READ: '读取', WRITE: '写入', HIGH: '高风险'},
			loading: false, saving: false, failed: false
		}
	},
	computed: {
		busy() { return this.loading || this.saving },
		registeredCount() { return this.tools.filter(t => t.registered).length },
		enabledCount() { return this.tools.filter(t => t.registered && t.enabled).length },
		filtered() {
			return this.tools.filter(t =>
				(!this.risk || this.risk === t.riskLevel) &&
				(!this.status || this.status === this.toolStatus(t)) &&
				(t.displayName + ' ' + t.toolName).toLowerCase().includes(this.keyword.toLowerCase()))
		}
	},
	created() { this.refresh() },
	methods: {
		// 下线记录仅保留历史信息，不能当作普通禁用工具直接开启。
		toolStatus(tool) {
			if (!tool.registered) return 'offline'
			return tool.enabled ? 'on' : 'off'
		},
		// 同组权限必须全部满足，组间只需满足其中一组。
		scopeText(groups) {
			const labels = {'blog:read': '读取文章', 'draft:read': '读取草稿', 'draft:write': '写入草稿', 'blog:publish': '发布文章'}
			return groups.map(group => group.map(s => labels[s] || s).join(' + ')).join(' 或 ')
		},
		async refresh() {
			this.loading = true
			try {
				const {data} = await listTools()
				this.tools = data
				this.failed = false
			} catch (e) {
				this.failed = true
			} finally {
				this.loading = false
			}
		},
		async change(row, enabled) {
			if (this.busy || this.failed) return
			this.saving = true
			const action = enabled ? '启用' : '禁用'
			try {
				if (!enabled || row.riskLevel === 'HIGH') {
					const impact = enabled ? '具备相应权限的应用将可使用此高风险工具。' : '所有关联应用将无法继续调用此工具。'
					await this.$confirm('确定' + action + '「' + row.displayName + '」？' + impact, '确认操作',
						{type: 'warning', confirmButtonText: '确认' + action})
				}
				// 不提前翻转开关。请求超时时写入可能已经完成，因此失败后也重新查询。
				try {
					await setToolEnabled(row.id, enabled)
					this.$message.success('已' + action + row.displayName)
				} catch (e) {
					this.$message.warning('未收到保存成功确认，请核对工具状态')
				}
				await this.refresh()
			} catch (e) {
				if (e !== 'cancel' && e !== 'close') this.$message.error('操作失败')
			} finally {
				this.saving = false
			}
		}
	}
}
</script>

<style scoped>
.filters { display: flex; flex-wrap: wrap; gap: 12px; margin: 20px 0; }
.filters .el-input { width: 240px; }
.filters .el-select { width: 155px; }
small, code, p { color: #606266; font-weight: normal; }
small { margin-left: 12px; }
</style>
