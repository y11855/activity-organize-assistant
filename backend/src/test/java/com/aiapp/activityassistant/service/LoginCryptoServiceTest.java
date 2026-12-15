package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：登录密码 RSA 加解密。
 */
class LoginCryptoServiceTest {

    @Test
    void passwordCanBeEncryptedByPublicKeyAndDecryptedByPrivateKey() throws Exception {
        LoginCryptoService cryptoService = new LoginCryptoService();
        String cipherText = encrypt(cryptoService.getPublicKey(), "123456");

        assertEquals("123456", cryptoService.decrypt(cipherText));
    }

    @Test
    void blankCipherTextIsRejected() {
        LoginCryptoService cryptoService = new LoginCryptoService();

        BusinessException exception = assertThrows(BusinessException.class,
                () -> cryptoService.decrypt(" "));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
    }

    @Test
    void invalidCipherTextIsRejected() {
        LoginCryptoService cryptoService = new LoginCryptoService();

        BusinessException exception = assertThrows(BusinessException.class,
                () -> cryptoService.decrypt("not-a-valid-cipher"));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
    }

    /**
     * 用服务端公开的 X.509 公钥按 PKCS#1 v1.5 加密，模拟浏览器端 JSEncrypt 的行为。
     */
    private String encrypt(String publicKeyBase64, String plainText) throws Exception {
        byte[] der = Base64.getDecoder().decode(publicKeyBase64);
        PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(der));
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, publicKey);
        return Base64.getEncoder().encodeToString(
                cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8)));
    }
}
