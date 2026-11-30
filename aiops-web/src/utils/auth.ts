// 登录态本地持久化：仅存 Token 与最小用户信息，绝不存密码。
const TOKEN_KEY = 'aiops_token'
const USER_KEY = 'aiops_user'

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

export function setToken(token: string): void {
  localStorage.setItem(TOKEN_KEY, token)
}

export function getStoredUser(): string | null {
  return localStorage.getItem(USER_KEY)
}

export function setStoredUser(userJson: string): void {
  localStorage.setItem(USER_KEY, userJson)
}

export function clearAuth(): void {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

export function hasToken(): boolean {
  return !!getToken()
}
