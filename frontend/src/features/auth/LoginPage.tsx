import { useState } from 'react'
import { ArrowRight, AudioLines, Lightbulb, MessageSquare, RotateCcw } from 'lucide-react'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { KakaoLoginButton } from './KakaoLoginButton'
import styles from './LoginPage.module.css'

const STEPS = ['첫 답변', '피드백', '다시 답하기']
const WAVE = [5, 10, 16, 9, 26, 36, 24, 11, 16, 7, 5, 9, 14, 23, 13, 19, 30, 39, 23, 10, 14, 9, 5, 8, 13, 23, 16, 9, 19, 30, 21, 14, 6, 12, 7, 4]

export function LoginPage({ loginFailed, expired }: { loginFailed: boolean; expired?: boolean }) {
  return (
    <div className={styles.landing}>
      <section className={styles.hero} aria-label="로그인">
        <p className={styles.eyebrow}>주니어 개발자를 위한 면접 연습</p>
        <h1 className={styles.title}>
          내가 만든 프로젝트,<br /><span>내 말로</span> 설명해요.
        </h1>
        <p className={styles.lead}>
          한 질문에 답하고, 고칠 점 하나를 짚어 봐요.<br />
          다시 말해 보면 달라진 부분이 보여요.
        </p>
        {expired && <ErrorBanner>로그인 시간이 지났어요. 다시 로그인하면 저장한 연습을 이어갈 수 있어요.</ErrorBanner>}
        {loginFailed && <ErrorBanner>로그인을 마치지 못했어요. 다시 시도해 주세요.</ErrorBanner>}
        <KakaoLoginButton />
        <p className={styles.note}>이력서 없이 바로 시작할 수 있어요.</p>
      </section>
      <PracticePreview />
    </div>
  )
}

function PracticePreview() {
  const [step, setStep] = useState(0)
  const retry = step === 2
  const Icon = retry ? RotateCcw : ArrowRight

  return (
    <section aria-label="연습 예시" className={styles.preview}>
      <div className={styles.panel}>
        <div className={styles.head}>
          <span className={styles.label}><MessageSquare size={16} fill="currentColor" aria-hidden="true" />연습 예시</span>
          <span className={styles.count}>{step + 1} / {STEPS.length}</span>
        </div>
        <h2 className={styles.question}>최근 프로젝트에서 본인이 맡은 기능 하나를 설명해 주세요.</h2>
        <div className={styles.answer} aria-live="polite">
          <div key={step} className={styles.scene}>
            <div className={styles.voice}>
              <AudioLines size={18} aria-hidden="true" />
              {retry ? '다시 한 답변' : '첫 답변'}
            </div>
            {step === 0 && (
              <div className={styles.wave} aria-hidden="true">
                {WAVE.map((height, i) => <i key={i} style={{ height }} />)}
              </div>
            )}
            {retry ? (
              <p>제가 맡은 부분은 <strong>예약 취소 API</strong>예요. 취소하면 남은 좌석 수가 복구되도록 구현했어요.</p>
            ) : (
              <p>팀에서 예약 기능을 만들었어요.</p>
            )}
            {step > 0 && (
              <div className={retry ? styles.review : styles.tip}>
                <span className={styles.label}>
                  <Lightbulb size={16} aria-hidden="true" />
                  {retry ? '달라진 점' : '다음에 바꿔 볼 한 가지'}
                </span>
                {retry ? '직접 만든 API와 그 동작을 구체적으로 설명했어요.' : '예약 과정에서 직접 구현한 부분을 한 문장으로 말해 보세요.'}
              </div>
            )}
          </div>
        </div>
        <button type="button" className={styles.next} onClick={() => setStep((step + 1) % STEPS.length)}>
          {['피드백 보기', '다시 한 답변 보기', '처음부터 보기'][step]}
          <Icon size={16} aria-hidden="true" />
        </button>
      </div>
      <div className={styles.steps} role="group" aria-label="예시 단계">
        {STEPS.map((name, i) => (
          <button type="button" key={name} aria-pressed={i === step} onClick={() => setStep(i)}>
            <span aria-hidden="true">{i + 1}</span>{name}
          </button>
        ))}
      </div>
    </section>
  )
}
