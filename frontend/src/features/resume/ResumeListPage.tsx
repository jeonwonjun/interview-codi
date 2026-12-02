import { useEffect, useState } from 'react'
import { ChevronRight, FilePlus, FileText } from 'lucide-react'
import { Link, useNavigate } from 'react-router'
import { Badge } from '../../shared/ui/Badge'
import { Button } from '../../shared/ui/Button'
import { EmptyState } from '../../shared/ui/EmptyState'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { formatDateTime } from '../practice/labels'
import { analysisLabel } from './analysisStatus'
import { MAX_RESUMES, resumeApi, type ResumeSummary } from './resumeApi'
import styles from './Resume.module.css'

type State = { status: 'loading' } | { status: 'loaded'; items: ResumeSummary[] } | { status: 'error' }

/** 내 이력서 목록. 하나를 골라 경험을 확인하고 연습을 시작한다. */
export function ResumeListPage() {
  const navigate = useNavigate()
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
  }, [])

  if (state.status === 'loading') {
    return null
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

      {state.status === 'error' && <ErrorBanner>이력서를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.</ErrorBanner>}

      {state.status === 'loaded' && items.length === 0 ? (
        <EmptyState
          icon={FileText}
          title="아직 넣은 이력서가 없어요"
          description="이력서를 붙여넣거나 PDF로 올리면, 적힌 프로젝트 경험마다 질문을 만들어 드려요."
          action={addButton}
        />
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
          {state.status === 'loaded' && (
            <div className={styles.actions}>
              {full && <span className={styles.caption}>이력서는 {MAX_RESUMES}개까지 둘 수 있어요. 쓰지 않는 이력서를 지워 주세요.</span>}
              {addButton}
            </div>
          )}
        </>
      )}
    </div>
  )
}
