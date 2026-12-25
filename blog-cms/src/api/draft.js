import axios from '@/util/request'

export function getDraftDataByQuery(queryInfo) {
	return axios({
		url: 'drafts',
		method: 'GET',
		params: {
			...queryInfo
		}
	})
}

export function deleteDraftById(id) {
	return axios({
		url: 'draft',
		method: 'DELETE',
		params: {
			id
		}
	})
}

export function saveDraft(blog) {
	return axios({
		url: 'draft',
		method: 'POST',
		data: {
			...blog
		}
	})
}

export function getDraftSnapshot(id) {
	return axios({
		url: 'draft/snapshot',
		method: 'GET',
		params: {
			id
		}
	})
}

export function updateDraft(blog, version) {
	return axios({
		url: 'draft',
		method: 'PUT',
		params: {version},
		data: {
			...blog
		}
	})
}

export function finishDraft(blog, version) {
	return axios({url: 'draft/finish', method: 'POST', params: {version}, data: blog})
}
