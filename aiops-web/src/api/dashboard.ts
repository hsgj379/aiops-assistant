import request from './request'
import type { DashboardStats } from '@/types/api'

export function getDashboardStats(): Promise<DashboardStats> {
  return request.get('/dashboard/stats')
}
