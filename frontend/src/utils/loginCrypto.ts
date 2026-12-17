// 工具函数：登录密码 RSA 加密（获取公钥并加密）
import JSEncrypt from 'jsencrypt'
import { request } from '@/api/request'

// 后端返回的 RSA 公钥（PEM 格式字符串）
interface PublicKeyVO {
  publicKey: string
}

/**
 * 登录密码加密：先向后端获取 RSA 公钥，再用公钥加密密码。
 *
 * 每次登录都重新取公钥，避免后端重启后仍使用旧公钥导致解密失败。
 * 加密失败时抛出异常，绝不降级为明文发送。
 *
 * 【答辩·密码加密】三个关键点：
 * ① 公钥每次登录前实时取（后端重启会重新生成密钥对，缓存旧公钥必然解密失败）；
 * ② 加密失败直接 throw，调用方 catch 后终止 —— 宁可不登录，也不明文传输；
 * ③ 这里只加密密码字段，不代表链路安全：真正的链路安全是 HTTPS，
 *    RSA 防的是"被动窃听"（抓包、代理、日志），防不了能篡改响应的主动中间人。
 */
export async function encryptPassword(password: string): Promise<string> {
  const { publicKey } = await request<PublicKeyVO>({
    url: '/auth/public-key',
    method: 'GET'
  })
  // 【答辩·密码加密】jsencrypt 的 encrypt() 返回 string | false，失败必须判断，不能当空串用
  const encryptor = new JSEncrypt()
  encryptor.setPublicKey(publicKey)
  const encrypted = encryptor.encrypt(password)
  if (!encrypted) {
    throw new Error('密码加密失败')
  }
  return encrypted
}
