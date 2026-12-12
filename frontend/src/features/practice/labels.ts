import type { CsTopic, Feedback, Practice } from './practiceApi'

export const CS_TOPIC_LABEL: Record<CsTopic, string> = {
  DATABASE: '데이터베이스',
  NETWORK: '네트워크',
  OS: '운영체제',
  DATA_STRUCTURE: '자료구조',
  ALGORITHM: '알고리즘',
  COMPUTER_ARCHITECTURE: '컴퓨터 구조',
  SOFTWARE_ENGINEERING: '소프트웨어 공학',
}

export function practiceModeLabel({ startMode, csTopic }: Pick<Practice, 'startMode' | 'csTopic'>): string {
  if (startMode === 'CS') {
    return csTopic ? `CS · ${CS_TOPIC_LABEL[csTopic]}` : 'CS 기본 면접'
  }
  return startMode === 'RESUME' ? '이력서 맞춤' : '프로젝트 경험'
}

export const FOCUS_LABEL: Record<NonNullable<Feedback['suggestionFocus']>, string> = {
  ACCURACY: '기술 설명',
  ANSWER: '질문에 대한 답',
  EVIDENCE: '근거',
  ORDER: '전달 순서',
}

export function formatDateTime(iso: string): string {
  return new Intl.DateTimeFormat('ko-KR', {
    month: 'long',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(iso))
}
