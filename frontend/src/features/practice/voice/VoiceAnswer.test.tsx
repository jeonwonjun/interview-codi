import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { RecordedAudio } from './useRecorder'
import { VoiceAnswer } from './VoiceAnswer'

function microphone() {
  const stopTrack = vi.fn()
  const close = vi.fn(async () => {})
  const stream = { getTracks: () => [{ stop: stopTrack }] }
  const getUserMedia = vi.fn(async () => stream)
  const start = vi.fn()
  let tick: FrameRequestCallback
  let elapsed = 0
  let volume = 0.2
  const now = performance.now.bind(performance)
  vi.spyOn(performance, 'now').mockImplementation(() => now() + elapsed)
  vi.stubGlobal('navigator', { ...navigator, mediaDevices: { getUserMedia } })
  vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => {
    tick = callback
    return 1
  })
  vi.stubGlobal('cancelAnimationFrame', vi.fn())
  vi.stubGlobal('URL', class extends URL {
    static createObjectURL = () => 'blob:recording'
    static revokeObjectURL = vi.fn()
  })
  vi.stubGlobal('AudioContext', class {
    close = close
    createMediaStreamSource = () => ({ connect: vi.fn() })
    createAnalyser = () => ({ getFloatTimeDomainData: (data: Float32Array) => data.fill(volume) })
  })
  vi.stubGlobal('MediaRecorder', class {
    static isTypeSupported = () => true
    state = 'inactive'
    onstop?: () => void
    ondataavailable?: (event: { data: Blob }) => void
    start() {
      start()
      this.state = 'recording'
    }
    stop() {
      this.state = 'inactive'
      this.ondataavailable?.({ data: new Blob(['recording']) })
      this.onstop?.()
    }
  })

  return {
    getUserMedia,
    stream,
    start,
    close,
    stopTrack,
    measure(ms: number, level = 0.2) {
      act(() => {
        volume = level
        elapsed = ms
        tick(performance.now())
      })
    },
  }
}

function renderAnswer(onSubmit: (audio: RecordedAudio) => Promise<boolean> = vi.fn(async () => true)) {
  const onRecordingChange = vi.fn()
  const view = render(
    <VoiceAnswer
      submitLabel="이 녹음 제출"
      busy={false}
      onUseText={vi.fn()}
      onUnavailable={vi.fn()}
      onRecordingChange={onRecordingChange}
      onSubmit={onSubmit}
    />,
  )
  return { ...view, onRecordingChange }
}

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('음성 답변', () => {
  it('1분이 지나도 계속 녹음하고, 제출 실패 후 같은 녹음을 다시 전송한다', async () => {
    const mic = microphone()
    let fail!: () => void
    const submit = vi.fn<(audio: RecordedAudio) => Promise<boolean>>()
      .mockImplementationOnce(() => new Promise((resolve) => {
        fail = () => resolve(false)
      }))
      .mockResolvedValue(true)
    const { onRecordingChange } = renderAnswer(submit)

    await userEvent.click(screen.getByRole('button', { name: '녹음 시작' }))
    mic.measure(61000)
    expect(screen.getByText('녹음 중')).toBeTruthy()
    expect(screen.getByText('1:01')).toBeTruthy()
    expect(onRecordingChange.mock.calls).toEqual([[true]])
    await userEvent.click(screen.getByRole('button', { name: '녹음 마치기' }))
    expect(onRecordingChange.mock.calls).toEqual([[true], [false]])
    expect(mic.stopTrack).toHaveBeenCalledOnce()
    expect(screen.getByText(/아직 제출하지 않았어요/)).toBeTruthy()

    const button = screen.getByRole('button', { name: '이 녹음 제출' })
    await userEvent.click(button)
    expect(screen.getByText('녹음을 올리고 있어요.')).toBeTruthy()
    expect(button.hasAttribute('disabled')).toBe(true)
    await act(async () => fail())
    expect(screen.getByText(/같은 녹음을 다시 제출/)).toBeTruthy()
    expect(screen.getByLabelText('제출 전 녹음 듣기').getAttribute('src')).toBe('blob:recording')
    await userEvent.click(button)
    expect(submit).toHaveBeenCalledTimes(2)
    expect(submit.mock.calls[0][0].blob).toBe(submit.mock.calls[1][0].blob)
    expect(mic.start).toHaveBeenCalledOnce()
  })

  it('3분에 자동 정지해도 스스로 제출하기 전까지 올리지 않는다', async () => {
    const mic = microphone()
    const submit = vi.fn(async () => true)
    const { onRecordingChange } = renderAnswer(submit)
    await userEvent.click(screen.getByRole('button', { name: '녹음 시작' }))
    mic.measure(180000)
    expect(screen.getByText(/3분이 되어 녹음을 멈췄어요/)).toBeTruthy()
    expect(onRecordingChange.mock.calls).toEqual([[true], [false]])
    expect(submit).not.toHaveBeenCalled()
  })

  it('백그라운드에서 화면 갱신이 멈춰도 3분이 되면 녹음을 마친다', async () => {
    vi.useFakeTimers()
    const mic = microphone()
    const submit = vi.fn(async () => true)
    const { onRecordingChange } = renderAnswer(submit)
    await act(async () => screen.getByRole('button', { name: '녹음 시작' }).click())
    mic.measure(100)

    act(() => vi.advanceTimersByTime(179_999))
    expect(screen.getByText('녹음 중')).toBeTruthy()
    act(() => vi.advanceTimersByTime(1))

    expect(screen.getByText(/3분이 되어 녹음을 멈췄어요/)).toBeTruthy()
    expect(onRecordingChange.mock.calls).toEqual([[true], [false]])
    expect(mic.stopTrack).toHaveBeenCalledOnce()
    expect(mic.close).toHaveBeenCalledOnce()
    expect(submit).not.toHaveBeenCalled()
  })

  it('녹음 중 화면을 떠나면 자동 정지 타이머도 해제한다', async () => {
    const mic = microphone()
    const schedule = vi.spyOn(window, 'setTimeout')
    const cancel = vi.spyOn(window, 'clearTimeout')
    const { unmount } = renderAnswer()
    await userEvent.click(screen.getByRole('button', { name: '녹음 시작' }))
    const index = schedule.mock.calls.findIndex(([, delay]) => delay === 180_000)
    expect(index).toBeGreaterThanOrEqual(0)
    unmount()
    expect(cancel).toHaveBeenCalledWith(schedule.mock.results[index].value)
    expect(mic.stopTrack).toHaveBeenCalledOnce()
  })

  it('무음은 제출하지 않고 다시 녹음하거나 글로 바꿀 수 있다', async () => {
    const mic = microphone()
    renderAnswer()
    await userEvent.click(screen.getByRole('button', { name: '녹음 시작' }))
    mic.measure(3000, 0)
    await userEvent.click(screen.getByRole('button', { name: '녹음 마치기' }))
    expect(screen.getByRole('alert').textContent).toContain('소리가 들리지 않았어요')
    expect(screen.queryByRole('button', { name: '이 녹음 제출' })).toBeNull()
    expect(screen.getByRole('button', { name: '글로 답하기' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '다시 녹음' }))
    expect(mic.start).toHaveBeenCalledTimes(2)
  })

  it('마이크 권한을 기다리는 중 화면을 떠나면 늦게 열린 마이크도 끈다', async () => {
    const mic = microphone()
    let grant!: () => void
    mic.getUserMedia.mockImplementationOnce(() => new Promise((resolve) => {
      grant = () => resolve(mic.stream)
    }))
    const { unmount, onRecordingChange } = renderAnswer()
    await userEvent.click(screen.getByRole('button', { name: '녹음 시작' }))
    expect(screen.getByText('마이크 사용을 허락해 주세요.')).toBeTruthy()
    unmount()
    await act(async () => grant())
    expect(mic.start).not.toHaveBeenCalled()
    expect(mic.stopTrack).toHaveBeenCalledOnce()
    expect(onRecordingChange).not.toHaveBeenCalled()
  })

  it('녹음 시작에 실패하면 마이크와 오디오 컨텍스트를 닫는다', async () => {
    const mic = microphone()
    mic.start.mockImplementationOnce(() => {
      throw new Error('unavailable')
    })
    const { onRecordingChange } = renderAnswer()
    await userEvent.click(screen.getByRole('button', { name: '녹음 시작' }))
    expect(screen.getByText(/녹음을 시작하지 못했어요/)).toBeTruthy()
    expect(mic.stopTrack).toHaveBeenCalledOnce()
    expect(mic.close).toHaveBeenCalledOnce()
    expect(onRecordingChange).not.toHaveBeenCalled()
  })
})
