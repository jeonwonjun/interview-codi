import { useCallback, useEffect, useRef, useState } from 'react'
import { Pencil, Play, RotateCcw, Trash2 } from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError } from '../../shared/api/client'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { ConfirmDialog } from '../../shared/ui/ConfirmDialog'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { IconButton } from '../../shared/ui/IconButton'
import { Pending } from '../../shared/ui/Pending'
import { useToast } from '../../shared/ui/toastContext'
import { formatDateTime } from '../practice/labels'
import { isActive, practiceApi } from '../practice/practiceApi'
import { type Resume, resumeApi } from './resumeApi'
import styles from './Resume.module.css'

const POLL_MS = 2_000
const SLOW_AFTER_MS = 60_000

type State = { status: 'loading' } | { status: 'loaded'; resume: Resume } | { status: 'not-found' } | { status: 'error' }

/**
 * 이력서 하나. 분석이 끝날 때까지 "경험을 찾는 중"으로 기다리고, 끝나면 경험을 골라 연습을 시작한다.
 * 실패하면 다시 찾기, 경험이 없으면 고쳐서 다시 저장하거나 자료 없이 연습하도록 안내한다.
 */
export function ResumeDetailPage() {
  const { resumeId } = useParams()
  const id = Number(resumeId)
  const navigate = useNavigate()
  const toast = useToast()
  const [state, setState] = useState<State>({ status: 'loading' })
  const [slow, setSlow] = useState(false)
  const [selected, setSelected] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [confirmingDelete, setConfirmingDelete] = useState(false)

  // 폴링 중 늦게 도착한 이전 응답이 최신 응답(다시 찾기 결과 등)을 덮어쓰지 않도록 요청 순번을 확인한다.
  const sequence = useRef(0)
  const load = useCallback(async () => {
    const mine = ++sequence.current
    try {
      const resume = await resumeApi.get(id)
      if (mine === sequence.current) {
        setState({ status: 'loaded', resume })
      }
    } catch (caught) {
      if (mine === sequence.current && !(caught instanceof ApiError && caught.isLoginRequired)) {
        setState({ status: caught instanceof ApiError && caught.status === 404 ? 'not-found' : 'error' })
      }
    }
  }, [id])

  useEffect(() => {
    void Promise.resolve().then(load)
  }, [load])

  const resume = state.status === 'loaded' ? state.resume : null
  const analyzing = resume != null && isActive(resume.analysis)

  // 분석이 끝날 때까지 상세를 다시 읽는다. 1분이 넘으면 오래 걸린다고 알린다.
  useEffect(() => {
    if (!analyzing) {
      return
    }
    const startedAt = Date.now()
    const timer = setInterval(() => {
      setSlow(Date.now() - startedAt >= SLOW_AFTER_MS)
      void load()
    }, POLL_MS)
    return () => {
      clearInterval(timer)
      setSlow(false)
    }
  }, [analyzing, load])

  // 경험이 하나면 고르지 않아도 되게 미리 골라 둔다.
  const experiences = resume?.experiences ?? []
  const chosen = selected ?? (experiences.length === 1 ? experiences[0].id : null)

  const run = async (action: () => Promise<void>, fallback: string) => {
    setBusy(true)
    setError(null)
    try {
      await action()
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : fallback)
    } finally {
      setBusy(false)
    }
  }

  const start = () =>
    run(async () => {
      const practice = await practiceApi.createFromResume(id, chosen!)
      navigate(`/practices/${practice.id}`)
    }, '연습을 시작하지 못했어요. 잠시 후 다시 시도해 주세요.')

  const retry = () =>
    run(async () => {
      const resume = await resumeApi.requestAnalysis(id)
      sequence.current++
      setState({ status: 'loaded', resume })
    }, '다시 찾기를 요청하지 못했어요. 잠시 후 다시 시도해 주세요.')

  const remove = async () => {
    setBusy(true)
    try {
      await resumeApi.remove(id)
      toast('이력서를 지웠어요.', 'success')
      navigate('/resumes', { replace: true })
    } catch {
      setConfirmingDelete(false)
      setBusy(false)
      setError('이력서를 지우지 못했어요. 잠시 후 다시 시도해 주세요.')
    }
  }

  if (state.status === 'loading') {
    return <Pending>이력서를 불러오고 있어요.</Pending>
  }
  if (state.status === 'not-found' || state.status === 'error' || resume == null) {
    return (
      <div className={styles.page}>
        <ErrorBanner>
          {state.status === 'not-found'
            ? '이력서를 찾을 수 없어요. 지웠거나 다른 계정의 이력서일 수 있어요.'
            : '이력서를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.'}
        </ErrorBanner>
        {state.status === 'error' && (
          <Button variant="secondary" onClick={() => void load()}>다시 불러오기</Button>
        )}
        <Link to="/resumes">내 이력서로</Link>
      </div>
    )
  }

  return (
    <div className={styles.page}>
      <div className={styles.header}>
        <div className={styles.titleBlock}>
          <h1 className={styles.title}>{resume.title}</h1>
          <p className={styles.caption}>{formatDateTime(resume.createdAt)} 저장</p>
        </div>
        <IconButton icon={Trash2} label="이력서 지우기" tone="danger" onClick={() => setConfirmingDelete(true)} />
      </div>

      {error && <ErrorBanner>{error}</ErrorBanner>}

      {analyzing ? (
        <Card>
          <Pending>
            {slow ? '경험을 찾는 데 오래 걸리고 있어요. 조금만 더 기다려 주세요.' : '이력서에서 연습할 경험을 찾고 있어요.'}
          </Pending>
          <p className={styles.caption}>이력서는 저장됐어요. 이 화면을 나가도 분석이 이어져요. 나중에 내 이력서에서 다시 열어 보세요.</p>
        </Card>
      ) : resume.analysis.status !== 'SUCCEEDED' ? (
        <Card>
          <h2 className={styles.heading}>경험을 찾지 못했어요</h2>
          <p className={styles.body}>잠시 문제가 있었어요. 이력서는 저장돼 있으니 다시 찾아 볼게요.</p>
          <div className={styles.actions}>
            <Button icon={RotateCcw} loading={busy} onClick={() => void retry()}>
              다시 찾기
            </Button>
          </div>
        </Card>
      ) : experiences.length === 0 ? (
        <Card>
          <h2 className={styles.heading}>프로젝트 경험을 찾지 못했어요</h2>
          <p className={styles.body}>
            무엇을 만들었고 어떤 문제를 해결했는지 적힌 부분이 있어야 질문을 만들 수 있어요. 프로젝트 내용을 더해 다시
            저장하거나, 자료 없이 바로 연습해 보세요.
          </p>
          <div className={styles.actions}>
            <Button variant="secondary" onClick={() => navigate('/')}>
              자료 없이 연습하기
            </Button>
            <Button icon={Pencil} onClick={() => navigate(`/resumes/new?from=${resume.id}`)}>
              고쳐서 다시 저장
            </Button>
          </div>
        </Card>
      ) : (
        <>
          <fieldset className={styles.experiences}>
            <legend className={styles.legend}>
              {experiences.length === 1 ? '이 경험으로 바로 시작할 수 있어요' : '어떤 경험으로 연습할까요?'}
            </legend>
            {experiences.map((experience) => (
              <label key={experience.id} className={styles.experience}>
                <input
                  className={styles.radio}
                  type="radio"
                  name="experience"
                  value={experience.id}
                  disabled={busy}
                  checked={chosen === experience.id}
                  onChange={() => setSelected(experience.id)}
                />
                <span className={styles.experienceText}>
                  <span className={styles.experienceName}>{experience.name}</span>
                  {experience.summary && <span className={styles.caption}>{experience.summary}</span>}
                </span>
              </label>
            ))}
          </fieldset>
          <div className={styles.actions}>
            <Button icon={Play} loading={busy} disabled={chosen == null} onClick={() => void start()}>
              이 경험으로 연습 시작
            </Button>
          </div>
        </>
      )}

      <Card tone="soft">
        <details>
          <summary className={styles.summaryToggle}>이력서 내용 보기</summary>
          <p className={styles.content}>{resume.content}</p>
        </details>
        {!analyzing && (
          <div className={styles.actions}>
            <Button variant="ghost" size="sm" icon={Pencil} onClick={() => navigate(`/resumes/new?from=${resume.id}`)}>
              고쳐서 새로 저장
            </Button>
          </div>
        )}
      </Card>

      <ConfirmDialog
        open={confirmingDelete}
        title="이 이력서를 지울까요?"
        confirmLabel="지우기"
        tone="danger"
        busy={busy}
        onConfirm={() => void remove()}
        onCancel={() => setConfirmingDelete(false)}
      >
        지운 이력서는 다시 볼 수 없어요. 이 이력서로 한 연습의 질문·답변·피드백은 기록으로 남고, 더 이어서 할 수는 없어요. 질문의 근거 문장과 녹음도 남아요. 함께 지우려면 연습 기록을 따로 삭제해 주세요.
      </ConfirmDialog>
    </div>
  )
}
