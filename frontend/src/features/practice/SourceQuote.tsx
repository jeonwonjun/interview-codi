import { ChevronRight } from 'lucide-react'
import styles from './Practice.module.css'

/** 이력서 질문의 근거 문장. 서버가 이력서 원문에서 찾은 그대로라 고치지 않고 보여 준다. */
export function SourceQuote({ quote }: { quote: string }) {
  return (
    <details className={styles.quote} open={quote.length <= 80}>
      <summary className={`${styles.label} ${styles.summary}`}>
        <ChevronRight className={styles.chevron} size={16} aria-hidden="true" />
        이력서에서 가져온 문장
      </summary>
      <blockquote className={styles.quoteText}>{quote}</blockquote>
    </details>
  )
}
