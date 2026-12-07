import { useState } from 'react'
import { LogOut } from 'lucide-react'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { ConfirmDialog } from '../../shared/ui/ConfirmDialog'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { useToast } from '../../shared/ui/toastContext'
import { withdraw } from '../auth/authApi'
import styles from './MyPage.module.css'

/** 내 정보. 앱에서는 아래 탭에 로그아웃 자리가 없어서 여기서 한다. 탈퇴도 여기서 한다. */
export function MyPage({ onLogout, onWithdrawn }: { onLogout: () => void; onWithdrawn: () => void }) {
  const toast = useToast()
  const [confirming, setConfirming] = useState(false)
  const [withdrawing, setWithdrawing] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const confirmWithdrawal = async () => {
    setWithdrawing(true)
    setError(null)
    try {
      await withdraw()
      toast('탈퇴했어요. 그동안 연습해 주셔서 고마워요.', 'success')
      onWithdrawn()
    } catch {
      setError('탈퇴하지 못했어요. 잠시 후 다시 시도해 주세요.')
      setWithdrawing(false)
      setConfirming(false)
    }
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>내 정보</h1>
      {error && <ErrorBanner>{error}</ErrorBanner>}
      <Card>
        <h2 className={styles.heading}>계정</h2>
        <p className={styles.body}>카카오 회원번호만 저장하고, 이름·이메일·프로필은 받지 않아요.</p>
        <div>
          <Button variant="secondary" icon={LogOut} onClick={onLogout}>
            로그아웃
          </Button>
        </div>
      </Card>
      <Card>
        <h2 className={styles.heading}>탈퇴</h2>
        <p className={styles.body}>
          연습 기록, 답변 녹음, 이력서를 모두 지우고 모든 기기에서 로그아웃해요. 지운 자료는 30일 뒤 완전히 파기해요.
        </p>
        <div>
          <Button variant="ghost" onClick={() => setConfirming(true)}>
            탈퇴하기
          </Button>
        </div>
      </Card>

      <ConfirmDialog
        open={confirming}
        title="탈퇴하고 모든 기록을 지울까요?"
        confirmLabel="탈퇴하기"
        tone="danger"
        busy={withdrawing}
        onConfirm={() => void confirmWithdrawal()}
        onCancel={() => setConfirming(false)}
      >
        연습 기록, 답변 녹음, 이력서를 다시 볼 수 없어요. 같은 카카오 계정으로 다시 가입해도 이전 기록은 이어지지 않아요.
      </ConfirmDialog>
    </div>
  )
}
