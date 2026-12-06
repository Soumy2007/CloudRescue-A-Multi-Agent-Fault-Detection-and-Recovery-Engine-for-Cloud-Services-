
export interface AuthResponse {
  token: string
  tokenType: string
  expiresIn: number
  username: string
  role: 'ADMIN' | 'VIEWER'
}

const TOKEN_KEY = 'cloudrescue_token'
const USER_KEY = 'cloudrescue_user'

export interface AuthUser {
  username: string
  role: 'ADMIN' | 'VIEWER'
}

export async function login(
  username: string,
  password: string
): Promise<AuthResponse> {
  const response = await fetch('/api/auth/login', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ username, password }),
  })

  if (!response.ok) {
    const error = await response.json().catch(() => null)
    throw new Error(error?.message || 'Invalid username or password')
  }

  const data: AuthResponse = await response.json()

  localStorage.setItem(TOKEN_KEY, data.token)
  localStorage.setItem(
    USER_KEY,
    JSON.stringify({
      username: data.username,
      role: data.role,
    })
  )

  return data
}

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

export function getUser(): AuthUser | null {
  const user = localStorage.getItem(USER_KEY)

  if (!user) return null

  try {
    return JSON.parse(user) as AuthUser
  } catch {
    logout()
    return null
  }
}

export function logout(): void {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}
