import { useState, useSyncExternalStore } from 'react'
import { CalendarDays, ChevronRight, Cpu, FileText, MessageSquareText, RotateCcw, Trash2 } from 'lucide-react'
import { Link } from 'react-router'
import { Badge } from '../../shared/ui/Badge'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { ConfirmDialog } from '../../shared/ui/ConfirmDialog'
import { EmptyState } from '../../shared/ui/EmptyState'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { IconButton } from '../../shared/ui/IconButton'
import { Pending } from '../../shared/ui/Pending'
import { useToast } from '../../shared/ui/toastContext'
import { formatDateTime, practiceModeLabel } from '../practice/labels'
import { practiceApi, type PracticeSummary } from '../practice/practiceApi'
import { PracticeScreen } from '../practice/PracticePage'
import { activityAt, dateKey, groupByDay, parseDateKey, streak } from '../records/calendar'
import { MonthCalendar } from '../records/MonthCalendar'
import { usePracticeSummaries } from '../records/usePracticeSummaries'
import styles from './HistoryPage.module.css'
import { useHistoryPosition } from './useHistoryPosition'

const dayTitle = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'long' })
const timeLabel = new Intl.DateTimeFormat('ko-KR', { hour: '2-digit', minute: '2-digit' })
const wideScreen = '(min-width: 1024px)'

function watchWidth(changed: () => void) {
  const media = window.matchMedia?.(wideScreen)
  media?.addEventListener('change', changed)
  return () => media?.removeEventListener('change', changed)
}

function showInline() {
  return window.matchMedia?.(wideScreen).matches ?? false
}

export function HistoryPage() {
  const { state, reload } = usePracticeSummaries()
  const { savedDay, remember } = useHistoryPosition(state.status === 'loaded')
  const [today] = useState(() => new Date())
  const [selected, setSelected] = useState<string | undefined>(savedDay)
  const [expandedId, setExpandedId] = useState<number | null>(null)
  const [target, setTarget] = useState<PracticeSummary | null>(null)
  const [confirming, setConfirming] = useState(false)
  const [removing, setRemoving] = useState(false)
  const [retrying, setRetrying] = useState(false)
  const inline = useSyncExternalStore(watchWidth, showInline)
  const toast = useToast()

  if (state.status === 'loading') {
    return <Pending>연습 기록을 불러오고 있어요.</Pending>
  }
  if (state.status === 'error') {
    return (
      <div className={styles.page}>
        <ErrorBanner>기록을 불러오지 못했어요. 잠시 후 다시 시도해 주세요.</ErrorBanner>
        <Button
          variant="secondary"
          icon={RotateCcw}
          loading={retrying}
          onClick={() => {
            setRetrying(true)
            void reload().finally(() => setRetrying(false))
          }}
        >
          다시 불러오기
        </Button>
      </div>
    )
  }

  // 시작만 한 연습은 달력에 점을 찍지 않지만 시작한 날 목록에서 열고 지울 수 있다.
  const items = [...state.items].sort((a, b) => activityAt(b).localeCompare(activityAt(a)))
  const byDay = groupByDay(items, activityAt)
  const answeredByDay = groupByDay(
    items.filter((item) => item.answerCount > 0),
    activityAt,
  )
  const counts = new Map([...answeredByDay].map(([key, list]) => [key, list.length]))
  const latestKey = items.length > 0 ? dateKey(new Date(activityAt(items[0]))) : null
  const selectedKey = selected ?? (byDay.has(dateKey(today)) || !latestKey ? dateKey(today) : latestKey)
  const dayItems = byDay.get(selectedKey) ?? []
  const visibleMonth = parseDateKey(selectedKey)
  const monthPrefix = selectedKey.slice(0, 7)
  const monthDays = [...answeredByDay.keys()].filter((key) => key.startsWith(monthPrefix)).length
  const days = streak(new Set(answeredByDay.keys()), today)

  const select = (key: string) => {
    setSelected(key)
    setExpandedId(null)
  }

  const changeMonth = (month: Date) => {
    const prefix = dateKey(month).slice(0, 7)
    const latestInMonth = [...byDay.keys()].find((day) => day.startsWith(prefix))
    const fallback = dateKey(today).startsWith(prefix) ? dateKey(today) : dateKey(month)
    select(latestInMonth ?? fallback)
  }

  const remove = async (item: PracticeSummary) => {
    setRemoving(true)
    try {
      await practiceApi.remove(item.id)
      setConfirming(false)
      if (expandedId === item.id) setExpandedId(null)
      toast('연습 기록을 삭제했어요.', 'success')
      await reload()
    } catch {
      setConfirming(false)
      toast('삭제하지 못했어요. 잠시 후 다시 시도해 주세요.', 'error')
    } finally {
      setRemoving(false)
    }
  }

  return (
    <div className={styles.page}>
      <div className={styles.heading}>
        <h1 className={styles.title}>연습 기록</h1>
        {items.length > 0 && (
          <p className={styles.stats}>
            {visibleMonth.getMonth() + 1}월 <strong>{monthDays}일</strong> 연습
            {days > 1 && (
              <>
                {' '}
                · 연속 <strong>{days}일</strong>
              </>
            )}
          </p>
        )}
      </div>

      {items.length === 0 ? (
        <EmptyState
          icon={CalendarDays}
          title="아직 연습 기록이 없어요."
          description="질문 하나에 답해 보면 달력에 표시돼요."
          action={
            <Link to="/" className={styles.startLink}>
              연습 시작하기
            </Link>
          }
        />
      ) : (
        <div className={styles.layout}>
          <Card className={styles.calendar}>
            <MonthCalendar
              month={visibleMonth}
              onMonthChange={changeMonth}
              counts={counts}
              selected={selectedKey}
              onSelect={select}
              today={today}
            />
          </Card>

          <section key={selectedKey} className={styles.day}>
            <h2 className={styles.dayTitle}>{dayTitle.format(parseDateKey(selectedKey))}</h2>
            {dayItems.length === 0 ? (
              <p className={styles.empty}>
                이 날은 연습하지 않았어요.
                {selectedKey === dateKey(today) && (
                  <>
                    {' '}
                    <Link to="/">지금 한 질문 답해 볼까요?</Link>
                  </>
                )}
              </p>
            ) : (
              <ul className={styles.list}>
                {dayItems.map((item) => {
                  const expandable = inline && !item.canProceed
                  const expanded = expandable && expandedId === item.id
                  const detailId = `practice-${item.id}`
                  return (
                    <li key={item.id}>
                      <div className={styles.item}>
                        {expandable ? (
                          <button
                            type="button"
                            className={styles.link}
                            aria-expanded={expanded}
                            aria-controls={expanded ? detailId : undefined}
                            onClick={() => setExpandedId(expanded ? null : item.id)}
                          >
                            <Summary item={item} />
                          </button>
                        ) : (
                          <Link
                            to={`/practices/${item.id}`}
                            className={styles.link}
                            onClick={() => remember(selectedKey)}
                          >
                            <Summary item={item} />
                          </Link>
                        )}
                        <IconButton
                          icon={Trash2}
                          tone="danger"
                          label={`${formatDateTime(item.createdAt)} 연습 삭제`}
                          onClick={() => {
                            setTarget(item)
                            setConfirming(true)
                          }}
                        />
                      </div>
                      {expanded && (
                        <section id={detailId} aria-label={`${formatDateTime(item.createdAt)} 연습 상세`}>
                          <PracticeScreen practiceId={item.id} embedded />
                        </section>
                      )}
                    </li>
                  )
                })}
              </ul>
            )}
          </section>
        </div>
      )}

      <ConfirmDialog
        open={confirming}
        title="연습 기록을 삭제할까요?"
        confirmLabel="삭제"
        tone="danger"
        busy={removing}
        onConfirm={() => target && void remove(target)}
        onCancel={() => setConfirming(false)}
      >
        {target && `${formatDateTime(target.createdAt)} 연습의 질문·답변·녹음·피드백을 다시 볼 수 없어요.`}
      </ConfirmDialog>
    </div>
  )
}

function Summary({ item }: { item: PracticeSummary }) {
  const ModeIcon = { EXPERIENCE: MessageSquareText, RESUME: FileText, CS: Cpu }[item.startMode]
  const status = item.canProceed ? '이어하기' : item.readOnlyReason === 'RESUME_DELETED' ? '이력서 삭제 · 열람만' : '마침'

  return (
    <>
      <span className={styles.info}>
        <span className={styles.row}>
          <span className={styles.mode}>
            <ModeIcon size={15} aria-hidden="true" />
            {practiceModeLabel(item)}
          </span>
          <span className={styles.time}>{timeLabel.format(new Date(activityAt(item)))}</span>
          <Badge tone={item.canProceed ? 'primary' : 'neutral'}>{status}</Badge>
        </span>
        {item.firstQuestion && <span className={styles.question}>{item.firstQuestion}</span>}
        <span className={styles.meta}>
          질문 {item.questionCount}개 · {item.answerCount > 0 ? `답변 ${item.answerCount}번` : '아직 답하지 않음'}
        </span>
      </span>
      <ChevronRight className={styles.chevron} size={18} aria-hidden="true" />
    </>
  )
}
