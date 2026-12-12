import { Keyboard, Mic, RotateCcw, Square } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Button } from '../../../shared/ui/Button'
import { Card } from '../../../shared/ui/Card'
import { PulseDot } from '../../../shared/ui/PulseDot'
import { formatClock, MAX_DURATION_MS } from './recording'
import { type RecordedAudio, useRecorder } from './useRecorder'
import styles from './Voice.module.css'

type Props = {
  submitLabel: string
  busy: boolean
  /** 녹음을 올린다. 실패하면 false를 돌려주고, 녹음은 지우지 않아 그대로 다시 보낼 수 있다. */
  onSubmit: (audio: RecordedAudio) => Promise<boolean>
  onUseText: () => void
  onUnavailable: (reason: 'denied' | 'no-device' | 'unsupported') => void
  onRecordingStart?: () => void
  onRecordingChange?: (recording: boolean) => void
  onCancel?: () => void
}

type Upload = 'idle' | 'sending' | 'failed'

export function VoiceAnswer({
  submitLabel,
  busy,
  onSubmit,
  onUseText,
  onUnavailable,
  onRecordingStart,
  onRecordingChange,
  onCancel,
}: Props) {
  const { state, start, stop, reset } = useRecorder()
  const [upload, setUpload] = useState<Upload>('idle')
  const recording = state.status === 'recording'
  const disabled = busy || upload === 'sending'

  useEffect(() => {
    if (state.status === 'unavailable') {
      onUnavailable(state.reason)
    }
  }, [state, onUnavailable])

  useEffect(() => {
    if (recording) {
      onRecordingChange?.(true)
      return () => onRecordingChange?.(false)
    }
  }, [recording, onRecordingChange])

  const begin = () => {
    setUpload('idle')
    onRecordingStart?.()
    void start()
  }

  const submit = async (audio: RecordedAudio) => {
    setUpload('sending')
    if (await onSubmit(audio)) {
      reset()
      setUpload('idle')
    } else {
      setUpload('failed')
    }
  }

  const alternatives = (
    <div className={styles.actions}>
      {onCancel && (
        <Button variant="ghost" size="sm" onClick={onCancel} disabled={disabled}>
          취소
        </Button>
      )}
      <Button variant="ghost" size="sm" icon={Keyboard} onClick={onUseText} disabled={disabled}>
        글로 답하기
      </Button>
    </div>
  )

  return (
    <Card as="div" aria-label="음성 답변">
      {state.status === 'recorded' ? (
        <Recorded
          audio={state.audio}
          submitLabel={submitLabel}
          disabled={disabled}
          upload={upload}
          onSubmit={() => void submit(state.audio)}
          onRetake={begin}
          alternatives={alternatives}
        />
      ) : (
        <div className={styles.recorder}>
          {recording && (
            <div className={styles.recordStatus}>
              <span className={styles.recordLabel} role="status">
                <PulseDot /> 녹음 중
              </span>
              <LevelMeter level={state.level} />
              <span className={styles.clock} aria-live="off">
                {formatClock(state.elapsedMs)} <span className={styles.clockLimit}>/ {formatClock(MAX_DURATION_MS)}</span>
              </span>
            </div>
          )}
          <button
            type="button"
            className={styles.recordButton}
            onClick={recording ? stop : begin}
            disabled={!recording && (disabled || state.status === 'requesting')}
          >
            <span className={recording ? styles.stopIcon : styles.startIcon} aria-hidden="true">
              {recording ? <Square size={22} fill="currentColor" /> : <Mic size={28} />}
            </span>
            {recording ? '녹음 마치기' : '녹음 시작'}
          </button>
          <p className={styles.hint} aria-live="polite">
            {recording
              ? '마치면 녹음을 들어보고 제출할 수 있어요.'
              : state.status === 'requesting'
                ? '마이크 사용을 허락해 주세요.'
                : state.status === 'error'
                  ? '녹음을 시작하지 못했어요. 다시 누르거나 글로 답해 주세요.'
                  : '1분 정도 편하게 말해 보세요. 최대 3분까지 녹음돼요.'}
          </p>
          {!recording && alternatives}
        </div>
      )}
    </Card>
  )
}

function Recorded({
  audio,
  submitLabel,
  disabled,
  upload,
  onSubmit,
  onRetake,
  alternatives,
}: {
  audio: RecordedAudio
  submitLabel: string
  disabled: boolean
  upload: Upload
  onSubmit: () => void
  onRetake: () => void
  alternatives: React.ReactNode
}) {
  if (audio.verdict !== 'ok') {
    return (
      <div className={styles.recorder}>
        <p role="alert">
          {audio.verdict === 'too-short'
            ? '녹음이 너무 짧아요. 2초 이상 말해 보세요.'
            : '소리가 들리지 않았어요. 마이크를 확인해 주세요.'}
        </p>
        <Button icon={RotateCcw} onClick={onRetake} disabled={disabled}>
          다시 녹음
        </Button>
        {alternatives}
      </div>
    )
  }

  return (
    <div className={styles.review}>
      <strong className={styles.reviewHeading}>내 녹음 · {formatClock(audio.durationMs)}</strong>
      {audio.autoStopped && <p>3분이 되어 녹음을 멈췄어요. 여기까지 제출할까요?</p>}
      <audio className={styles.player} controls src={audio.url} aria-label="제출 전 녹음 듣기" />
      <p className={styles.hint} role="status">
        {upload === 'sending'
          ? '녹음을 올리고 있어요.'
          : upload === 'failed'
            ? '녹음은 이 화면에 남아 있어요. 같은 녹음을 다시 제출할 수 있어요.'
            : '아직 제출하지 않았어요. 이 화면을 떠나면 녹음이 사라져요.'}
      </p>
      <div className={styles.reviewActions}>
        <Button variant="secondary" icon={RotateCcw} onClick={onRetake} disabled={disabled}>
          다시 녹음
        </Button>
        <Button onClick={onSubmit} disabled={disabled} loading={upload === 'sending'}>
          {submitLabel}
        </Button>
      </div>
      {alternatives}
    </div>
  )
}

/** 말소리(RMS 약 0.05~0.3)가 막대 대부분을 채우도록 늘려 보여 준다. */
function LevelMeter({ level }: { level: number }) {
  const bars = 12
  const filled = Math.min(bars, Math.round(Math.sqrt(level / 0.3) * bars))
  return (
    <div className={styles.meter} aria-hidden="true">
      {Array.from({ length: bars }, (_, index) => (
        <span key={index} className={index < filled ? styles.barOn : styles.bar} />
      ))}
    </div>
  )
}
