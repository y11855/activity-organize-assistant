// 端到端示例：登录页的渲染、登录方式切换与空表单校验
// 不依赖后端接口，仅验证前端页面与交互
import { test, expect } from '@playwright/test'

test.describe('登录页', () => {
  test.beforeEach(async ({ page }) => {
    await page.goto('/login')
  })

  test('未登录访问根路径时跳转到登录页并渲染关键元素', async ({ page }) => {
    await page.goto('/')

    await expect(page).toHaveURL(/\/login$/)
    await expect(page.locator('.login__title')).toHaveText('活动管家')
    await expect(page.getByPlaceholder('请输入用户名')).toBeVisible()
    await expect(page.getByPlaceholder('请输入密码')).toBeVisible()
    await expect(page.getByPlaceholder('请输入验证码')).toBeVisible()
    // 两种登录方式各有一个提交按钮，用 :visible 只取当前展示的那个
    await expect(page.locator('.login__submit:visible')).toBeVisible()
  })

  test('切换到邮箱验证码登录后展示邮箱输入框', async ({ page }) => {
    await page.getByRole('tab', { name: '邮箱验证码登录' }).click()

    await expect(page.getByPlaceholder('请输入已绑定的邮箱')).toBeVisible()
    await expect(page.getByPlaceholder('请输入用户名')).toBeHidden()
  })

  test('空表单直接提交时给出提示且停留在登录页', async ({ page }) => {
    await page.locator('.login__submit:visible').click()

    await expect(page.getByText('请输入用户名、密码和验证码')).toBeVisible()
    await expect(page).toHaveURL(/\/login$/)
  })
})
