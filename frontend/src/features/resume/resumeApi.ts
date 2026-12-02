import { api } from '../../shared/api/client'
import type { AiRequest } from '../practice/practiceApi'

/** 본문 상한. 서버도 같은 값으로 막는다(공백만은 안 됨, 글자 수는 코드 포인트). */
export const MAX_CONTENT_LENGTH = 10_000
export const MAX_TITLE_LENGTH = 100
export const MAX_RESUMES = 20
/** 서버의 PDF 상한(5MB). 넘으면 올리기 전에 막는다. */
export const MAX_PDF_BYTES = 5 * 1024 * 1024

export type ResumeExperience = {
  id: number
  orderNo: number
  name: string
  summary: string | null
}

export type Resume = {
  id: number
  title: string
  content: string
  createdAt: string
  /** 가장 최근 분석 요청. 끝나기 전에는 experiences가 비어 있다. */
  analysis: AiRequest
  /** 성공한 분석이 찾은 경험. 경험을 찾지 못했으면 분석이 성공해도 비어 있다. */
  experiences: ResumeExperience[]
}

export type ResumeSummary = {
  id: number
  title: string
  createdAt: string
  analysisStatus: AiRequest['status']
  experienceCount: number
}

export function lengthOf(text: string): number {
  return [...text].length
}

export const resumeApi = {
  list: () => api.get<{ items: ResumeSummary[] }>('/api/resumes').then((response) => response.items),
  get: (resumeId: number) => api.get<Resume>(`/api/resumes/${resumeId}`),
  create: (clientRequestId: string, title: string, content: string) =>
    api.post<Resume>('/api/resumes', { clientRequestId, title, content }),
  requestAnalysis: (resumeId: number) => api.post<Resume>(`/api/resumes/${resumeId}/analysis-requests`),
  remove: (resumeId: number) => api.delete<void>(`/api/resumes/${resumeId}`),
  /** PDF에서 글만 뽑는다. 서버는 아무것도 저장하지 않는다. */
  extractPdfText: (file: File) =>
    api
      .post<{ text: string }>('/api/resumes/pdf-text', new Blob([file], { type: 'application/pdf' }))
      .then((response) => response.text),
}
