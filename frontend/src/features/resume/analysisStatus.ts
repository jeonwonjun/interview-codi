import type { AiRequestStatus } from '../practice/practiceApi'

/** 목록·상세에서 쓰는 분석 상태 이름. 실패와 "찾지 못함"을 구분한다. */
export function analysisLabel(status: AiRequestStatus, experienceCount: number): string {
  switch (status) {
    case 'PENDING':
    case 'RUNNING':
      return '경험을 찾는 중'
    case 'SUCCEEDED':
      return experienceCount > 0 ? `경험 ${experienceCount}개` : '경험을 찾지 못함'
    default:
      return '찾지 못함 · 다시 찾기 필요'
  }
}
