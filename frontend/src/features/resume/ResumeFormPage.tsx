import { useEffect, useRef, useState } from 'react'
import { FileUp } from 'lucide-react'
import { useNavigate, useSearchParams } from 'react-router'
import { ApiError } from '../../shared/api/client'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { Pending } from '../../shared/ui/Pending'
import { TextArea } from '../../shared/ui/TextArea'
import { TextField } from '../../shared/ui/TextField'
import { lengthOf, MAX_CONTENT_LENGTH, MAX_PDF_BYTES, MAX_TITLE_LENGTH, resumeApi } from './resumeApi'
import styles from './Resume.module.css'

const PDF_NOTICE = 'PDF에서 글을 불러왔어요. 표나 2단 편집은 순서가 섞였을 수 있으니 확인하고 고쳐 주세요.'

/**
 * 이력서 넣기. 붙여넣거나 PDF에서 글을 불러와 확인·수정한 뒤 저장한다(PDF 원본은 저장하지 않는다).
 * {@code ?from=ID}로 열면 그 이력서를 불러와 고쳐서 새 이력서로 저장한다(수정본은 새 행).
 */
export function ResumeFormPage() {
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const fromId = Number(searchParams.get('from')) || null
  const [title, setTitle] = useState('')
  const [content, setContent] = useState('')
  const [loadingSource, setLoadingSource] = useState(fromId != null)
  const [extracting, setExtracting] = useState(false)
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const fileInput = useRef<HTMLInputElement>(null)
  // 같은 저장을 다시 보낼 때(네트워크 오류 등) 같은 값을 써서 서버가 이력서를 한 번만 만들게 한다.
  const clientRequestId = useRef(crypto.randomUUID())

  useEffect(() => {
    if (fromId == null) {
      return
    }
    let cancelled = false
    resumeApi
      .get(fromId)
      .then((resume) => {
        if (!cancelled) {
          setTitle(resume.title)
          setContent(resume.content)
        }
      })
      .catch(() => !cancelled && setError('고칠 이력서를 불러오지 못했어요. 새로 입력해 주세요.'))
      .finally(() => !cancelled && setLoadingSource(false))
    return () => {
      cancelled = true
    }
  }, [fromId])

  const contentLength = lengthOf(content.trim())
  const titleLength = lengthOf(title.trim())
  const tooLong = lengthOf(content) > MAX_CONTENT_LENGTH
  const canSave = !saving && titleLength > 0 && contentLength > 0 && !tooLong && !extracting

  const choosePdf = async (file: File | undefined) => {
    if (!file) {
      return
    }
    setError(null)
    setNotice(null)
    if (file.size > MAX_PDF_BYTES) {
      setError('PDF는 5MB, 10쪽까지 올릴 수 있어요. 내용을 붙여넣어 주세요.')
      return
    }
    setExtracting(true)
    try {
      const text = await resumeApi.extractPdfText(file)
      setContent(text)
      if (!title.trim()) {
        setTitle([...file.name.replace(/\.pdf$/i, '')].slice(0, MAX_TITLE_LENGTH).join(''))
      }
      setNotice(PDF_NOTICE)
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : 'PDF를 보내지 못했어요. 잠시 후 다시 시도해 주세요.')
    } finally {
      setExtracting(false)
    }
  }

  const save = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!canSave) return
    setSaving(true)
    setError(null)
    try {
      const resume = await resumeApi.create(clientRequestId.current, title.trim(), content)
      clientRequestId.current = crypto.randomUUID()
      navigate(`/resumes/${resume.id}`, { replace: true })
    } catch (caught) {
      setError(
        caught instanceof ApiError
          ? caught.message
          : '서버에 연결하지 못했어요. 입력한 내용은 그대로 있어요. 잠시 후 다시 저장해 주세요.',
      )
      setSaving(false)
    }
  }

  if (loadingSource) {
    return <Pending>원본 이력서를 불러오고 있어요.</Pending>
  }

  return (
    <div className={styles.page}>
      <div className={styles.titleBlock}>
        <h1 className={styles.title}>{fromId != null ? '이력서 고쳐서 저장' : '이력서 넣기'}</h1>
        <p className={styles.lead}>
          {fromId != null
            ? '고친 내용은 새 이력서로 저장돼요. 원래 이력서와 그 연습 기록은 그대로 남아요.'
            : '저장하면 적힌 프로젝트 경험을 찾아 경험마다 질문을 만들어요.'}
        </p>
      </div>

      {error && <ErrorBanner>{error}</ErrorBanner>}

      <Card as="div">
        <form className={styles.form} onSubmit={save}>
          <TextField
            label="이력서 이름"
            disabled={extracting || saving}
            value={title}
            maxLength={MAX_TITLE_LENGTH}
            placeholder="예: 백엔드 지원용 이력서"
            onChange={(event) => setTitle(event.target.value)}
          />

          <div className={styles.pdfRow}>
            <input
              ref={fileInput}
              className={styles.hiddenInput}
              type="file"
              accept="application/pdf,.pdf"
              aria-label="PDF 파일 고르기"
              onChange={(event) => {
                void choosePdf(event.target.files?.[0])
                event.target.value = ''
              }}
            />
            <Button
              variant="secondary"
              size="sm"
              icon={FileUp}
              loading={extracting}
              disabled={saving}
              onClick={() => fileInput.current?.click()}
            >
              PDF에서 불러오기
            </Button>
            <span className={styles.caption}>
              {extracting ? 'PDF에서 글을 읽고 있어요.' : '5MB, 10쪽까지. 서버에서 글만 추출하고 PDF 원본은 보관하지 않아요.'}
            </span>
          </div>

          <TextArea
            label="이력서 내용"
            disabled={extracting || saving}
            value={content}
            placeholder="프로젝트에서 맡은 일과 해결한 문제가 담긴 이력서 내용을 붙여넣어 주세요."
            hint={tooLong ? undefined : notice ?? `${lengthOf(content).toLocaleString()} / ${MAX_CONTENT_LENGTH.toLocaleString()}자`}
            error={
              tooLong
                ? `${lengthOf(content).toLocaleString()}자예요. ${MAX_CONTENT_LENGTH.toLocaleString()}자까지 저장할 수 있어요. 연습할 경험 위주로 줄여 주세요.`
                : undefined
            }
            rows={9}
            onChange={(event) => {
              setContent(event.target.value)
              setNotice(null)
            }}
          />

          <div className={styles.privacy}>
            <strong>저장 전에 내용을 확인해 주세요</strong>
            <p>저장하면 이 본문이 서버에 남아요. 질문을 만들 때는 이메일과 전화번호를 가린 뒤 AI에 보내요. 이름이나 주소 등 불필요한 정보는 미리 지워 주세요.</p>
            <p>이력서를 지워도 이미 만든 질문과 근거 문장은 연습 기록에 남아요.</p>
          </div>
          <div className={styles.actions}>
            <Button variant="ghost" onClick={() => navigate(fromId != null ? `/resumes/${fromId}` : '/resumes')} disabled={saving}>
              취소
            </Button>
            <Button type="submit" loading={saving} disabled={!canSave}>
              저장하고 경험 찾기
            </Button>
          </div>
        </form>
      </Card>
    </div>
  )
}
