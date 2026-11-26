import request from './request'

/**
 * 账号密码登录
 * @param {{ username: string, password: string }} data
 * @returns {Promise<{ userId: string, role: string, token: string, avatar: string }>} LoginVO
 */
export function loginApi(data) {
  return request.post('/auth/login', data)
}

/**
 * 退出登录（后端幂等：token 无效也返回成功）
 */
export function logoutApi() {
  return request.post('/auth/logout')
}

/**
 * 获取当前登录用户信息（用于校验 token 有效性与回显用户资料）
 * @returns {Promise<{ userId: string, role: string, avatar: string }>}
 */
export function getCurrentUserApi() {
  return request.get('/auth/me')
}

/**
 * 修改当前登录用户密码（成功后后端会注销当前登录态）
 * @param {{ oldPassword: string, newPassword: string }} data
 */
export function changePasswordApi(data) {
  return request.put('/user/password', data)
}
