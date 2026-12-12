import { useEffect, useState } from 'react'
import { ChevronRight, FilePlus, FileText, ListChecks, MessageSquareText } from 'lucide-react'
import { Link, useNavigate } from 'react-router'
import { Badge } from '../../shared/ui/Badge'
import { Button } from '../../shared/ui/Button'
import { Pending } from '../../shared/ui/Pending'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { formatDateTime } from '../practice/labels'
import { analysisLabel } from './analysisStatus'
import { MAX_RESUMES, resumeApi, type ResumeSummary } from './resumeApi'
import styles from './Resume.module.css'

type State = { status: 'loading' } | { status: 'loaded'; items: ResumeSummary[] } | { status: 'error' }

/** 내 이력서 목록. 하나를 골라 경험을 확인하고 연습을 시작한다. */
export function ResumeListPage() {
  const navigate = useNavigate()
  const [loadNo, setLoadNo] = useState(0)
  const [state, setState] = useState<State>({ status: 'loading' })

  useEffect(() => {
    let cancelled = false
    resumeApi
      .list()
      .then((items) => !cancelled && setState({ status: 'loaded', items }))
      .catch(() => !cancelled && setState({ status: 'error' }))
    return () => {
      cancelled = true
    }
  }, [loadNo])

  if (state.status === 'loading') {
    return <Pending>이력서를 불러오고 있어요.</Pending>
  }
  const items = state.status === 'loaded' ? state.items : []
  const full = items.length >= MAX_RESUMES
  const addButton = (
    <Button icon={FilePlus} onClick={() => navigate('/resumes/new')} disabled={full}>
      이력서 넣기
    </Button>
  )

  return (
    <div className={styles.page}>
      <div className={styles.header}>
        <div className={styles.titleBlock}>
          <h1 className={styles.title}>내 이력서</h1>
          <p className={styles.lead}>이력서에 적은 경험으로 맞춤 질문을 만들어요.</p>
        </div>
      </div>

      {state.status === 'error' ? (
        <>
          <ErrorBanner>이력서를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.</ErrorBanner>
          <div className={styles.actions}>
            <Button variant="secondary" onClick={() => {
              setState({ status: 'loading' })
              setLoadNo((n) => n + 1)
            }}>다시 불러오기</Button>
          </div>
        </>
      ) : items.length === 0 ? (
        <section className={styles.intro} aria-label="이력서 연습 예시">
          <h2 className={styles.heading}>아직 넣은 이력서가 없어요</h2>
          <p className={styles.lead}>예를 들어 좌석 예약 프로젝트를 적었다면 이렇게 연습할 수 있어요.</p>
          <ol className={styles.steps}>
            <li>
              <div className={styles.example}>
                <FileText size={24} aria-hidden="true" />
                <p>“예약 취소 API에서 남은 좌석 수를 복구했습니다.”</p>
              </div>
              <strong>1. 이력서 넣기</strong>
              PDF에서 글을 불러오거나 직접 붙여넣어요.
            </li>
            <li>
              <div className={styles.example}>
                <ListChecks size={24} aria-hidden="true" />
                <p>좌석 예약 서비스</p>
              </div>
              <strong>2. 경험 고르기</strong>
              AI가 찾은 프로젝트 중 하나를 골라요.
            </li>
            <li>
              <div className={styles.example}>
                <MessageSquareText size={24} aria-hidden="true" />
                <p>예약을 취소하면 좌석 수가 어떻게 바뀌나요?</p>
              </div>
              <strong>3. 내 경험으로 답하기</strong>
              질문의 근거가 된 문장을 보며 답해요.
            </li>
          </ol>
          {addButton}
        </section>
      ) : (
        <>
          <ul className={styles.list}>
            {items.map((item) => (
              <li key={item.id}>
                <Link to={`/resumes/${item.id}`} className={styles.item}>
                  <span className={styles.itemText}>
                    <span className={styles.itemTitle}>{item.title}</span>
                    <span className={styles.caption}>{formatDateTime(item.createdAt)} 저장</span>
                  </span>
                  <Badge tone={item.analysisStatus === 'SUCCEEDED' && item.experienceCount > 0 ? 'primary' : 'neutral'}>
                    {analysisLabel(item.analysisStatus, item.experienceCount)}
                  </Badge>
                  <ChevronRight className={styles.chevron} size={18} aria-hidden="true" />
                </Link>
              </li>
            ))}
          </ul>
          <div className={styles.actions}>
              {full && <span className={styles.caption}>이력서는 {MAX_RESUMES}개까지 둘 수 있어요. 쓰지 않는 이력서를 지워 주세요.</span>}
              {addButton}
          </div>
        </>
      )}
    </div>
  )
}
