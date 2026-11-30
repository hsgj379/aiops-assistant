import request from './request'
import type { HealthInfo } from '@/types/api'

export function getHealth(): Promise<HealthInfo> {
  return request.get('/health')
}
