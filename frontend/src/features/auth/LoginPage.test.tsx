import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, it } from 'vitest'
import { LoginPage } from './LoginPage'
import { KAKAO_LOGIN_URL } from './authApi'

it('예시를 건너뛰고 바로 로그인하거나 답변이 달라지는 과정을 살펴본다', async () => {
  render(<LoginPage loginFailed={false} />)
  const link = screen.getByRole('link', { name: '카카오 로그인' })
  expect(link.getAttribute('href')).toBe(KAKAO_LOGIN_URL)
  await userEvent.click(screen.getByRole('button', { name: '피드백 보기' }))
  expect(screen.getByText(/직접 구현한 부분/)).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: '다시 한 답변 보기' }))
  expect(screen.getByText('예약 취소 API')).toBeTruthy()
  expect(screen.getByText('달라진 점')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: '첫 답변' }))
  expect(screen.queryByText('달라진 점')).toBeNull()
  expect(link.isConnected).toBe(true)
})

it('로그인 실패 후에도 예시와 로그인 경로를 유지한다', () => {
  render(<LoginPage loginFailed />)
  expect(screen.getByRole('alert').textContent).toContain('로그인을 마치지 못했어요')
  expect(screen.getByRole('link', { name: '카카오 로그인' })).toBeTruthy()
  expect(screen.getByRole('region', { name: '연습 예시' })).toBeTruthy()
})
