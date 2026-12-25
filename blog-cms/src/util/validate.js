/**
 * @param {string} path
 * @returns {Boolean}
 */
export function isExternal(path) {
  return /^(https?:|mailto:|tel:)/.test(path)
}

// 仅用于菜单展示与路由守卫，管理接口的授权由 Spring Security 独立校验。
export function isAdmin() {
  try {
    return JSON.parse(window.localStorage.getItem('user') || '{}').role === 'ROLE_admin'
  } catch {
    return false
  }
}

/**
 * https://developer.mozilla.org/zh-CN/docs/Web/HTML/Element/img
 * @param {string} fileName
 * @returns {Boolean}
 */
export function isImgExt(fileName) {
  return /\.(apng|avif|bmp|gif|ico|cur|jpg|jpeg|jfif|pjpeg|pjp|png|svg|tif|tiff|webp)$/i.test(fileName)
}
