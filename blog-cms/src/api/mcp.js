import request from '@/util/request'

const base = 'mcp/authorizations'

export const getMcpOverview = days => request({url: 'mcp/overview', method: 'get', params: {days}})

export const getPublishDefaults = () => request({url: 'mcp/publish-defaults', method: 'get'})
export const savePublishDefaults = data => request({url: 'mcp/publish-defaults', method: 'put', data})

export const listGrants = params => request({url: base, method: 'get', params})
export const getGrant = id => request({url: base + '/' + id, method: 'get'})

// 更新时附带打开弹窗时的版本，拒绝用旧快照覆盖另一处操作。
export const saveRemark = (id, version, remark) =>
	request({url: base + '/' + id + '/remark', method: 'put', data: {version, remark}})
export const saveScopes = (id, version, scopes) =>
	request({url: base + '/' + id + '/scopes', method: 'put', data: {version, scopes}})
export const savePublishPolicy = (id, version, publishPolicy) =>
	request({url: base + '/' + id + '/publish-policy', method: 'put', data: {version, publishPolicy}})
export const revokeGrant = (id, version) =>
	request({url: base + '/' + id + '/revoke', method: 'post', data: {version}})

export const listLogs = params => request({url: 'mcp/logs', method: 'get', params})

export const listTools = () => request({url: 'mcp/tools', method: 'get'})
export const setToolEnabled = (id, enabled) =>
	request({url: 'mcp/tools/' + id + '/status', method: 'put', data: {enabled}})
