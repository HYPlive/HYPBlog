<template>
	<div class="grants">
		<header>
			<div>
				<h2>授权应用</h2>
				<p>每条记录代表一次独立授权。可用备注区分不同设备上的同名应用。</p>
			</div>
			<el-button icon="el-icon-refresh" size="small" @click="load" :loading="loading">刷新</el-button>
		</header>
		<el-form inline size="small" @submit.native.prevent="search">
			<el-form-item>
				<el-input v-model="query.keyword" placeholder="搜索应用名称或备注" clearable maxlength="255"
					prefix-icon="el-icon-search" @clear="search"/>
			</el-form-item>
			<el-form-item>
				<el-select v-model="query.status" placeholder="全部状态" clearable @change="search">
					<el-option v-for="(value, key) in states" :key="key" :label="value.name" :value="key"/>
				</el-select>
			</el-form-item>
			<el-form-item>
				<el-button type="primary" native-type="submit">查询</el-button>
				<el-button @click="reset">重置</el-button>
			</el-form-item>
		</el-form>
		<el-table v-loading="loading" :data="rows" row-key="id" :empty-text="emptyText">
			<el-table-column label="应用 / 授权编号" min-width="168">
				<template v-slot="{row}">
					<strong>{{ row.clientName }}</strong>
					<div class="secondary">#{{ row.id }} {{ row.remark || '' }}</div>
				</template>
			</el-table-column>
			<el-table-column prop="username" label="授权账号" min-width="100"/>
			<el-table-column label="授权权限" min-width="184">
				<template v-slot="{row}">
					<el-tag v-for="s in row.scopes" :key="s" :type="s === 'blog:publish' ? 'warning' : 'info'"
						size="mini" class="permission">{{ labels[s] || s }}</el-tag>
				</template>
			</el-table-column>
			<el-table-column label="发布策略" width="112">
				<template v-slot="{row}">
					<el-tag size="small" :type="policies[row.publishPolicy].type">{{ policies[row.publishPolicy].name }}</el-tag>
				</template>
			</el-table-column>
			<el-table-column label="最近使用 / 到期时间" width="200">
				<template v-slot="{row}">
					<span v-if="row.lastUsedTime">{{ row.lastUsedTime | dateFormat }}</span>
					<span v-else>尚未使用</span>
					<div class="secondary">至 {{ earliest(row) | dateFormat }}</div>
				</template>
			</el-table-column>
			<el-table-column label="状态" width="96">
				<template v-slot="{row}">
					<el-tag :type="states[row.status].type" size="small">{{ states[row.status].name }}</el-tag>
				</template>
			</el-table-column>
			<el-table-column label="操作" width="270" fixed="right">
				<template v-slot="{row}">
					<el-button type="text" @click="open(row, 'detail')">详情</el-button>
					<el-button type="text" @click="open(row, 'remark')">备注</el-button>
					<el-button type="text" v-if="row.status === 'ACTIVE'" @click="open(row, 'scopes')">权限</el-button>
					<el-button type="text" v-if="row.status === 'ACTIVE'" @click="open(row, 'policy')">发布策略</el-button>
					<el-button type="text" class="danger" v-if="canRevoke(row)" @click="open(row, 'revoke')">撤销</el-button>
				</template>
			</el-table-column>
		</el-table>
		<div class="pages">
			<el-pagination background layout="total, sizes, prev, pager, next" :current-page="query.pageNum"
				:page-size="query.pageSize" :page-sizes="[10,20,30,50]" :total="total"
				@size-change="resize" @current-change="turn"/>
		</div>
		<el-dialog :title="titles[mode]" :visible.sync="visible" width="540px" top="8vh" :close-on-click-modal="false"
			:show-close="!saving" :close-on-press-escape="!saving" append-to-body custom-class="mcp-dialog">
			<div v-if="current" class="panel">
				<div class="identity">
					<strong>{{ current.clientName }} · #{{ current.id }}</strong>
					<el-tag size="small" :type="states[current.status].type">{{ states[current.status].name }}</el-tag>
				</div>
				<p v-if="current.remark">{{ current.remark }}</p>
				<dl v-if="mode === 'detail'">
					<dt>授权账号</dt><dd>{{ current.username }}</dd>
					<dt>客户端 ID</dt><dd>{{ current.clientId }}</dd>
					<dt>授权 ID</dt><dd>{{ current.grantId }}</dd>
					<dt>资源地址</dt><dd>{{ current.resource }}</dd>
					<dt>原始权限</dt><dd>{{ scopeNames(current.originalScopes) }}</dd>
					<dt>当前权限</dt><dd>{{ scopeNames(current.scopes) }}</dd>
					<dt>发布策略</dt><dd>{{ policies[current.publishPolicy].name }}</dd>
					<dt>授权时间</dt><dd>{{ current.authTime | dateFormat }}</dd>
					<dt>最近使用</dt><dd><span v-if="current.lastUsedTime">{{ current.lastUsedTime | dateFormat }}</span><span v-else>尚未使用</span></dd>
					<dt>授权到期</dt><dd>{{ current.expireTime | dateFormat }}</dd>
					<dt>注册到期</dt><dd>{{ current.clientExpireTime | dateFormat }}</dd>
					<template v-if="current.revokeTime">
						<dt>撤销时间</dt><dd>{{ current.revokeTime | dateFormat }}</dd>
						<dt>撤销原因</dt><dd>{{ reasons[current.revokeReason] || current.revokeReason }}</dd>
					</template>
				</dl>
				<template v-if="mode === 'remark'">
					<p>备注仅用于识别这条授权，留空可清除。</p>
					<el-input v-model="remark" maxlength="255" placeholder="例如：家中电脑" show-word-limit/>
				</template>
				<template v-if="mode === 'scopes'">
					<p>仅可在原始授权范围内调整。新增其他权限需由客户端重新申请授权。</p>
					<el-checkbox-group v-model="scopes">
						<el-checkbox v-for="(name, scope) in labels" :key="scope" :label="scope"
							:disabled="!current.originalScopes.includes(scope)">
							{{ name }} <small>{{ scope }}</small>
						</el-checkbox>
					</el-checkbox-group>
					<p v-if="scopeError" class="danger">{{ scopeError }}</p>
					<p v-else-if="current.publishPolicy !== 'DISABLED' && !scopes.includes('blog:publish')" class="danger">
						移除发布权限会将策略重置为禁止发布。恢复权限后需重新设置策略。
					</p>
					<p v-else>保存后下次请求按新权限校验，客户端可能需要重新连接。</p>
				</template>
				<template v-if="mode === 'policy'">
					<p>仅调整这条授权。所有发布操作仍受全局工具开关控制。</p>
					<el-radio-group v-model="policy">
						<el-radio v-for="(item, key) in policies" :key="key" :label="key"
							:disabled="key !== 'DISABLED' && !canPublish">{{ item.name }}</el-radio>
					</el-radio-group>
					<p v-if="!canPublish">需要同时具备读取草稿和发布文章权限。请先在「权限」中调整，超出原始范围需重新授权。</p>
					<p v-else :class="{danger: policy === 'DIRECT'}">{{ policies[policy].description }}</p>
				</template>
				<template v-if="mode === 'revoke'">
					<p>确认撤销账号「{{ current.username }}」的这条授权？</p>
					<p>访问令牌和刷新令牌将同时失效，应用需重新授权才能恢复访问。其他独立授权不受影响。</p>
				</template>
			</div>
			<span slot="footer">
				<el-button :disabled="saving" @click="visible=false">{{ mode === 'detail' ? '关闭' : '取消' }}</el-button>
				<el-button v-if="mode !== 'detail'" :type="mode === 'revoke' ? 'danger' : 'primary'"
					:disabled="(mode === 'scopes' && !!scopeError) || (mode === 'policy' && policy === current.publishPolicy)" :loading="saving" @click="save">
					{{ mode === 'revoke' ? '确认撤销' : mode === 'policy' && policy === 'DIRECT' ? '允许直接发布' : '保存' }}
				</el-button>
			</span>
		</el-dialog>
	</div>
</template>

<script>
import {listGrants, getGrant, saveRemark, saveScopes, savePublishPolicy, revokeGrant} from '@/api/mcp'

export default {
	name: 'McpAuthorizations',
	data() {
		return {
			query: {keyword: '', status: '', pageSize: 10, pageNum: 1},
			rows: [], total: 0, loading: false, failed: false, listRequest: 0, detailRequest: 0,
			mode: 'detail', current: null, remark: '', scopes: [], visible: false, saving: false,
			titles: {detail: '授权详情', remark: '编辑备注', scopes: '调整权限', policy: '发布策略', revoke: '撤销授权'},
			policy: 'DISABLED',
			policies: {
				DISABLED: {name: '禁止发布', type: 'info', description: '应用无法调用发布工具。其他权限仍有效。'},
				APPROVAL: {name: '审批发布', type: 'warning', description: '应用尝试发布时将收到人工审核提示。请在草稿箱核对并手动发布，当前不会生成审批单。'},
				DIRECT: {name: '直接发布', type: 'danger', description: '该应用可以直接公开发布草稿，无需逐篇确认。仅对可信应用开启。'}
			},
			states: {
				ACTIVE: {name: '有效', type: 'success'}, EXPIRED: {name: '已过期', type: 'info'},
				REVOKED: {name: '已撤销', type: 'danger'}, DISABLED: {name: '已停用', type: 'warning'}
			},
			labels: {'blog:read': '读取文章', 'draft:read': '读取草稿', 'draft:write': '创建和修改草稿', 'blog:publish': '发布文章'},
			reasons: {ADMIN_REVOKE: '管理员撤销', CLIENT_REVOKE: '客户端撤销', REFRESH_REPLAY: '重复使用刷新令牌'}
		}
	},
	computed: {
		// 策略只能收紧已有 OAuth 权限，最终以 Java 校验为准。
		canPublish() { return this.scopes.includes('draft:read') && this.scopes.includes('blog:publish') },
		emptyText() {
			if (this.failed) return '加载失败，请刷新重试'
			return this.query.keyword || this.query.status ? '没有匹配的授权记录' : '暂无授权应用'
		},
		scopeError() {
			if (!this.scopes.length) return '至少保留一项权限。如需停止访问，请撤销授权。'
			if (this.scopes.includes('blog:publish') && !this.scopes.includes('draft:read')) return '发布文章需要同时勾选读取草稿。'
			return ''
		}
	},
	created() { this.load() },
	methods: {
		// 客户端注册先到期时，即使授权本身仍有效也不能再使用。
		earliest(row) { return Math.min(new Date(row.expireTime).getTime(), new Date(row.clientExpireTime).getTime()) },
		scopeNames(items) { return items.map(s => this.labels[s] || s).join('、') },
		canRevoke(row) { return ['ACTIVE', 'DISABLED'].includes(row.status) },
		search() { this.query.pageNum = 1; this.load() },
		reset() { this.query.keyword = ''; this.query.status = ''; this.search() },
		resize(size) { this.query.pageSize = size; this.search() },
		turn(page) { this.query.pageNum = page; this.load() },
		async load() {
			// 快速切换筛选条件时只使用最后一次响应，避免慢请求覆盖当前页。
			const request = ++this.listRequest
			this.loading = true
			this.failed = false
			try {
				const {data} = await listGrants({...this.query})
				if (request !== this.listRequest) return
				this.rows = data.list
				this.total = data.total
				if (!this.rows.length && this.query.pageNum > 1) {
					this.turn(Math.max(1, Math.ceil(data.total / this.query.pageSize)))
				}
			} catch {
				if (request === this.listRequest) {
					this.failed = true
					this.rows = []
					this.total = 0
				}
			} finally {
				if (request === this.listRequest) this.loading = false
			}
		},
		async open(row, mode) {
			// 操作前取最新版本，使用独立表单副本，取消时不会改动列表。
			const request = ++this.detailRequest
			try {
				const {data} = await getGrant(row.id)
				if (request !== this.detailRequest) return
				if ((['scopes', 'policy'].includes(mode) && data.status !== 'ACTIVE') || (mode === 'revoke' && !this.canRevoke(data))) {
					this.$message.warning('授权状态已改变，列表已刷新')
					return this.load()
				}
				this.current = data
				this.remark = data.remark || ''
				this.scopes = [...data.scopes]
				this.policy = data.publishPolicy
				this.mode = mode
				this.visible = true
			} catch {
				this.load()
			}
		},
		async save() {
			if (this.saving || (this.mode === 'scopes' && this.scopeError)) return
			this.saving = true
			const {id, version} = this.current
			try {
				const actions = {
					remark: () => saveRemark(id, version, this.remark),
					scopes: () => saveScopes(id, version, this.scopes),
					policy: () => savePublishPolicy(id, version, this.policy),
					revoke: () => revokeGrant(id, version)
				}
				const result = await actions[this.mode]()
				this.$message.success(result.msg)
			} catch {
				// 请求拦截器已给出失败原因。版本冲突或超时后重新读取，禁止自动重试写操作。
			} finally {
				this.saving = false
				this.visible = false
				this.load()
			}
		}
	}
}
</script>

<style scoped>
header, .identity { display:flex; align-items:center; justify-content:space-between; gap:16px; }
header { margin-bottom:20px; }
h2 { font-size:20px; margin:0; color:#303133; }
p { color:#606266; line-height:1.7; margin:8px 0; }
.secondary, small { font-size:12px; color:#727a87; margin-top:4px; }
.permission { margin:2px 4px 2px 0; }
.danger { color:#d84040; }
.pages { overflow-x:auto; }
.panel { overflow-wrap:anywhere; }
.identity { margin-bottom:16px; }
.identity strong { font-size:17px; }
dl { display:grid; grid-template-columns:92px 1fr; row-gap:14px; line-height:1.6; }
dt { color:#717986; }
dd { margin:0; }
.el-checkbox { display:block; padding:10px 0; }
small { margin-left:8px; }
</style>
<style>
.mcp-dialog { max-width:94vw; }
.mcp-dialog .el-dialog__body { padding:12px 24px; }
</style>
