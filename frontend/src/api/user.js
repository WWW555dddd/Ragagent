import request from '@/api/request'

export function getUserPageApi(params) {
  return request.get('/user/page', { params })
}

export function createUserApi(data) {
  return request.post('/user', data)
}

export function updateUserApi(id, data) {
  return request.put(`/user/${id}`, data)
}

export function resetUserPasswordApi(id, newPassword) {
  return request.put(`/user/${id}/password`, { newPassword })
}

export function deleteUserApi(id) {
  return request.delete(`/user/${id}`)
}
