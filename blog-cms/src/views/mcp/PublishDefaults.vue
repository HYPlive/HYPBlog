<template>
	<section class="defaults">
		<h2>默认发布设置</h2>
		<p>适用于后台和 MCP 新建的文章与草稿。单篇文章可以单独调整，已有内容保留原设置。</p>
		<el-alert v-if="failed" type="error" title="加载失败，请重新加载设置" :closable="false"/>
		<el-card shadow="never" v-loading="loading">
			<div v-if="form">
				<div class="option" v-for="item in options" :key="item.key">
					<div>
						<strong>{{ item.title }}</strong>
						<p>{{ item.description }}</p>
					</div>
					<el-switch v-model="form[item.key]" :disabled="saving" :aria-label="item.title"/>
				</div>
			</div>
			<footer>
				<span>{{ dirty ? '有未保存的更改' : '' }}</span>
				<el-button :disabled="saving || loading" @click="load">重新加载</el-button>
				<el-button type="primary" :disabled="!dirty || loading" :loading="saving" @click="save">保存设置</el-button>
			</footer>
		</el-card>
	</section>
</template>

<script>
import {getPublishDefaults, savePublishDefaults} from '@/api/mcp'

export default {
	name: 'McpPublishDefaults',
	data() {
		return {
			form: null, original: null, loading: false, saving: false, failed: false,
			options: [
				{key: 'appreciation', title: '赞赏', description: '在文章中显示赞赏入口。'},
				{key: 'recommend', title: '推荐', description: '将文章标记为推荐文章。'},
				{key: 'commentEnabled', title: '评论', description: '允许读者在文章下发表评论。'},
				{key: 'top', title: '置顶', description: '文章发布后在列表中优先展示。'}
			]
		}
	},
	computed: {
		dirty() {
			return !!this.form && this.options.some(item => this.form[item.key] !== this.original[item.key])
		}
	},
	created() { this.load() },
	methods: {
		// 表单与服务器快照分离。保存成功后使用服务端返回的新版本。
		apply(data) {
			this.original = data
			this.form = {...data}
			this.failed = false
		},
		async load() {
			if (this.dirty) {
				try {
					await this.$confirm('重新加载将放弃当前更改，是否继续？', '重新加载设置')
				} catch { return }
			}
			this.loading = true
			try {
				this.apply((await getPublishDefaults()).data)
			} catch {
				this.failed = true
			} finally {
				this.loading = false
			}
		},
		async save() {
			if (!this.dirty || this.saving) return
			this.saving = true
			try {
				const result = await savePublishDefaults({...this.form})
				this.apply(result.data)
				this.$message.success(result.msg)
			} catch {
				// 拦截器提示错误，保留用户选择以便核对版本冲突。
			} finally {
				this.saving = false
			}
		}
	}
}
</script>

<style scoped>
.defaults { max-width: 760px; }
h2 { margin: 0; font-size: 20px; }
p { color: #606266; line-height: 1.6; margin: 8px 0 20px; }
.option, footer { display: flex; align-items: center; gap: 16px; }
.option { padding: 18px 4px; justify-content: space-between; border-bottom: 1px solid #ebeef5; }
.option:first-child { padding-top: 0; }
.option p { margin: 4px 0 0; font-size: 14px; }
footer { padding-top: 20px; flex-wrap: wrap; }
footer span { margin-right: auto; font-size: 13px; color: #946100; }
footer .el-button { margin-left: 0; }
</style>
