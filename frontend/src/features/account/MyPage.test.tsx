import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ToastProvider } from '../../shared/ui/ToastProvider'
import { fakeServer } from '../../test/fakeServer'
import { MyPage } from './MyPage'

afterEach(() => {
  vi.unstubAllGlobals()
})

function renderPage(onWithdrawn = vi.fn()) {
  render(
    <ToastProvider>
      <MyPage onLogout={vi.fn()} onWithdrawn={onWithdrawn} />
    </ToastProvider>,
  )
  return onWithdrawn
}

describe('탈퇴', () => {
  it('확인 창에서 탈퇴하기를 눌러야 탈퇴하고 로그인 화면으로 돌아간다', async () => {
    const server = fakeServer({ 'DELETE /api/me': () => ({ status: 204 }) })
    const onWithdrawn = renderPage()

    await userEvent.click(screen.getByRole('button', { name: '탈퇴하기' }))
    const dialog = await screen.findByRole('dialog', { name: '탈퇴하고 모든 기록을 지울까요?' })
    expect(server.calls).toHaveLength(0)

    await userEvent.click(within(dialog).getByRole('button', { name: '탈퇴하기' }))

    expect(await screen.findByText('탈퇴했어요. 그동안 연습해 주셔서 고마워요.')).toBeTruthy()
    expect(server.calls.map((call) => call.key)).toEqual(['DELETE /api/me'])
    expect(onWithdrawn).toHaveBeenCalledOnce()
  })

  it('취소하면 탈퇴하지 않는다', async () => {
    const server = fakeServer({ 'DELETE /api/me': () => ({ status: 204 }) })
    const onWithdrawn = renderPage()

    await userEvent.click(screen.getByRole('button', { name: '탈퇴하기' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: '취소' }))

    expect(server.calls).toHaveLength(0)
    expect(onWithdrawn).not.toHaveBeenCalled()
  })

  it('탈퇴하지 못하면 알리고 로그인 상태를 유지한다', async () => {
    fakeServer({ 'DELETE /api/me': () => ({ status: 500, body: { title: 'Internal Server Error' } }) })
    const onWithdrawn = renderPage()

    await userEvent.click(screen.getByRole('button', { name: '탈퇴하기' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: '탈퇴하기' }))

    expect(await screen.findByText('탈퇴하지 못했어요. 잠시 후 다시 시도해 주세요.')).toBeTruthy()
    expect(onWithdrawn).not.toHaveBeenCalled()
  })
})
