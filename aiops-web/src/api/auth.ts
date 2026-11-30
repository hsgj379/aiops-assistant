import request from './request'
import type { AuthResponse, UserInfo } from '@/types/api'

export function login(username: string, password: string): Promise<AuthResponse> {
  return request.post('/auth/login', { username, password })
}

export function register(payload: {
  username: string
  password: string
  email?: string
}): Promise<UserInfo> {
  return request.post('/auth/register', payload)
}

export function getMe(): Promise<UserInfo> {
  return request.get('/auth/me')
}
