import { useLayoutEffect, useRef, useState } from 'react'
import {
  ArrowRight,
  ChevronRight,
  CodeXml,
  Cpu,
  Database,
  FileText,
  GitBranch,
  History,
  Layers,
  MessageSquareText,
  Mic,
  Monitor,
  Network,
  Play,
  RotateCcw,
} from 'lucide-react'
import { useNavigate } from 'react-router'
import { PageColumns } from '../../shared/ui/AppShell'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { Pending } from '../../shared/ui/Pending'
import { CS_TOPIC_LABEL, formatDateTime, practiceModeLabel } from '../practice/labels'
import { CS_TOPICS, type CsTopic, practiceApi, type PracticeSummary } from '../practice/practiceApi'
import { activityAt } from '../records/calendar'
import { usePracticeSummaries } from '../records/usePracticeSummaries'
import styles from './HomePage.module.css'

const TOPIC_ICON = {
  DATABASE: Database,
  NETWORK: Network,
  OS: Monitor,
  DATA_STRUCTURE: Layers,
  ALGORITHM: GitBranch,
  COMPUTER_ARCHITECTURE: Cpu,
  SOFTWARE_ENGINEERING: CodeXml,
}

type StartChoice = 'EXPERIENCE' | CsTopic | null

function mostRecentPractice(items: PracticeSummary[]) {
  return items.reduce<PracticeSummary | undefined>((latest, item) => {
    if (!item.canProceed) return latest
    return !latest || Date.parse(activityAt(item)) > Date.parse(activityAt(latest)) ? item : latest
  }, undefined)
}

export function HomePage() {
  const { state, reload } = usePracticeSummaries()
  const navigate = useNavigate()
  const [startingMode, setStartingMode] = useState<StartChoice>(null)
  const starting = startingMode != null
  const [retrying, setRetrying] = useState(false)
  const [error, setError] = useState<'EXPERIENCE' | 'CS' | null>(null)
  const ongoing = state.status === 'loaded' ? mostRecentPractice(state.items) : undefined

  const start = async (topic?: CsTopic) => {
    setStartingMode(topic ?? 'EXPERIENCE')
    setError(null)
    try {
      const practice = await (topic ? practiceApi.createCs(topic) : practiceApi.create())
      navigate(`/practices/${practice.id}`)
    } catch {
      setError(topic ? 'CS' : 'EXPERIENCE')
      setStartingMode(null)
    }
  }

  const retry = async () => {
    setRetrying(true)
    await reload()
    setRetrying(false)
  }

  return (
    <PageColumns>
      <div className={styles.page}>
        <header className={styles.header}>
          <h1 className={styles.title}>{ongoing ? '지난 연습을 이어갈까요?' : '한 질문부터 시작해 볼까요?'}</h1>
          <p className={styles.lead}>
            {ongoing
              ? '새 연습을 시작해도 이전 답변은 기록에 남아요.'
              : '프로젝트 경험이나 CS 개념을 말로 설명해 보세요. 글로 답해도 좋아요.'}
          </p>
        </header>

        {state.status === 'loading' && <Pending>최근 연습을 불러오고 있어요.</Pending>}
        {state.status === 'error' && (
          <div className={styles.error}>
            <ErrorBanner>최근 연습을 불러오지 못했어요. 새 연습은 시작할 수 있어요.</ErrorBanner>
            <Button variant="secondary" icon={RotateCcw} loading={retrying} onClick={() => void retry()}>
              다시 불러오기
            </Button>
          </div>
        )}
        {ongoing && (
          <Card className={styles.ongoing}>
            <div className={styles.details}>
              <span className={styles.label}>
                <History size={16} aria-hidden="true" />
                {formatDateTime(activityAt(ongoing))} · 진행 중
              </span>
              <h2 className={styles.choiceTitle}>
                {practiceModeLabel(ongoing)} 연습
              </h2>
              {ongoing.firstQuestion && <p className={styles.preview}>{ongoing.firstQuestion}</p>}
              <p className={styles.meta}>
                질문 {ongoing.questionCount}개 · {ongoing.answerCount ? `답변 ${ongoing.answerCount}번` : '아직 답하지 않음'}
              </p>
            </div>
            <Button icon={Play} disabled={starting} onClick={() => navigate(`/practices/${ongoing.id}`)}>
              이어하기
            </Button>
          </Card>
        )}

        {state.status !== 'loading' && (
          <div className={styles.newPractice}>
            {ongoing && <h2 className={styles.startTitle}>새 연습 시작하기</h2>}
            {error === 'EXPERIENCE' && <ErrorBanner>연습을 시작하지 못했어요. 잠시 후 다시 시도해 주세요.</ErrorBanner>}
            <div className={styles.choices}>
              <Card className={styles.choice}>
                <div className={styles.illustration} aria-hidden="true">
                  <MessageSquareText size={36} />
                  <span className={styles.detailIcon}>
                    <Mic size={16} />
                  </span>
                </div>
                <h2 className={styles.choiceTitle}>자료 없이 바로 연습</h2>
                <p className={styles.description}>프로젝트 경험을 설명해 보세요. 답변에 맞춰 꼬리질문이 이어져요.</p>
                <Button
                  block
                  variant={ongoing ? 'secondary' : 'primary'}
                  icon={ArrowRight}
                  onClick={() => void start()}
                  loading={startingMode === 'EXPERIENCE'}
                  disabled={starting}
                >
                  연습 시작하기
                </Button>
              </Card>

              <Card className={styles.choice}>
                <div className={styles.illustration} aria-hidden="true">
                  <FileText size={36} />
                  <span className={styles.detailIcon}>
                    <MessageSquareText size={16} />
                  </span>
                </div>
                <h2 className={styles.choiceTitle}>이력서로 맞춤 연습</h2>
                <p className={styles.description}>이력서에서 경험을 고르면 근거가 된 문장과 함께 질문을 보여 드려요.</p>
                <Button variant="secondary" block disabled={starting} onClick={() => navigate('/resumes')}>
                  이력서로 시작하기
                </Button>
              </Card>
            </div>
            <CsPractice
              startingMode={startingMode}
              failed={error === 'CS'}
              onStart={(topic) => void start(topic)}
            />
          </div>
        )}
      </div>
    </PageColumns>
  )
}

function CsPractice({
  startingMode,
  failed,
  onStart,
}: {
  startingMode: StartChoice
  failed: boolean
  onStart: (topic: CsTopic) => void
}) {
  const [expanded, setExpanded] = useState(false)
  const panel = useRef<HTMLDivElement>(null)

  useLayoutEffect(() => {
    if (expanded) panel.current?.scrollIntoView?.({ block: 'nearest' })
  }, [expanded, failed])

  return (
    <div className={styles.cs} ref={panel}>
      <h2>
        <button
          className={styles.csToggle}
          type="button"
          aria-expanded={expanded}
          aria-controls="cs-topics"
          aria-label="CS 기본 면접"
          aria-describedby="cs-hint"
          disabled={startingMode != null}
          onClick={() => setExpanded(!expanded)}
        >
          <span className={styles.csIcon}>
            <Cpu size={24} aria-hidden="true" />
          </span>
          <span className={styles.details}>
            <span className={styles.choiceTitle}>CS 기본 면접</span>
            <span className={styles.csHint} id="cs-hint">
              {expanded
                ? '주제를 고르면 기본 개념부터 물어봐요. 답변에 맞춰 꼬리질문도 받을 수 있어요.'
                : '주제를 고르면 기본 개념부터 물어봐요.'}
            </span>
          </span>
          <ChevronRight size={20} aria-hidden="true" className={styles.chevron} />
        </button>
      </h2>
      <div id="cs-topics" hidden={!expanded}>
        <div role="group" aria-label="CS 면접 주제" className={styles.topics}>
          {CS_TOPICS.map((topic) => (
            <Button
              key={topic}
              variant="secondary"
              icon={TOPIC_ICON[topic]}
              loading={startingMode === topic}
              disabled={startingMode != null}
              onClick={() => onStart(topic)}
            >
              {CS_TOPIC_LABEL[topic]}
            </Button>
          ))}
        </div>
        {failed && <ErrorBanner>CS 연습을 시작하지 못했어요. 주제를 다시 눌러 주세요.</ErrorBanner>}
      </div>
    </div>
  )
}
