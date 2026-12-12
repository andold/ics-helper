package kr.andold.ics.helper.service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PostConstruct;
import kr.andold.utils.Utility;
import lombok.extern.slf4j.Slf4j;

/**
 * 사용자 설정 저장소: <user.data.path>/config.json. (household-helper ConfigService 방식) #12
 * 키가 'secret.'으로 시작하면 암호화해 저장하고, 읽을 때 복호화한다.
 */
@Slf4j
@Service
public class ConfigService {
	private static final String PREFIX_REQUIRE_ENCRYPT = "secret.";

	//	업로드 서버(ICS/연락처 웹앱 API) HTTP Basic 인증
	public static final String KEY_SERVER_ID = "server.id";
	public static final String KEY_SERVER_PASSWORD = PREFIX_REQUIRE_ENCRYPT + "server.password";

	private final ObjectMapper mapper = new ObjectMapper();
	private final Map<String, Object> configData = new ConcurrentHashMap<>();
	private File file;

	private static String userDataPath;
	@Value("${user.data.path:C:/data/test-ics-helper}")
	public void setUserDataPath(String value) {
		log.info("{} setUserDataPath(『{}』)", Utility.indentMiddle(), value);
		userDataPath = value;
	}

	static class CryptoUtil {
		// 16바이트 고정 (AES-128)
		private static final String SECRET_KEY = "1234567890abcdef";
		private static final String INIT_VECTOR = "abcdef1234567890";

		static String encrypt(String plainText) {
			try {
				Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
				cipher.init(Cipher.ENCRYPT_MODE, keySpec(), iv());
				return Base64.getEncoder().encodeToString(cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8)));
			} catch (Exception e) {
				throw new RuntimeException("Encryption failed", e);
			}
		}

		static String decrypt(String cipherText) {
			try {
				Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
				cipher.init(Cipher.DECRYPT_MODE, keySpec(), iv());
				return new String(cipher.doFinal(Base64.getDecoder().decode(cipherText)), StandardCharsets.UTF_8);
			} catch (Exception e) {
				throw new RuntimeException("Decryption failed", e);
			}
		}

		private static SecretKeySpec keySpec() {
			return new SecretKeySpec(SECRET_KEY.getBytes(StandardCharsets.UTF_8), "AES");
		}

		private static IvParameterSpec iv() {
			return new IvParameterSpec(INIT_VECTOR.getBytes(StandardCharsets.UTF_8));
		}
	}

	@PostConstruct
	public void init() {
		file = new File(userDataPath, "config.json");
		loadConfig();
	}

	public synchronized void loadConfig() {
		if (!file.exists()) {
			log.info("{} loadConfig() - 설정 파일 없음 - 『{}』", Utility.indentMiddle(), file);
			return;
		}

		try {
			Map<String, Object> data = mapper.readValue(file, new TypeReference<>() {});
			configData.clear();
			configData.putAll(data);
		} catch (IOException e) {
			log.error("{} loadConfig() - 『{}』 - {}", Utility.indentMiddle(), file, e.getLocalizedMessage(), e);
		}
	}

	public String getString(String key) {
		Object value = resolveValue(key, configData.get(key));
		return value == null ? "" : value.toString();
	}

	public synchronized void update(String key, Object value) {
		Object finalValue = value;
		// 민감정보는 암호화 후 저장
		if (isSecret(key) && value instanceof String text) {
			finalValue = CryptoUtil.encrypt(text);
		}
		configData.put(key, finalValue);

		try {
			Files.createDirectories(file.getParentFile().toPath());
			mapper.writerWithDefaultPrettyPrinter().writeValue(file, configData);
		} catch (IOException e) {
			log.error("{} update(『{}』) - 『{}』 - {}", Utility.indentMiddle(), key, file, e.getLocalizedMessage(), e);
		}
	}

	/** 키가 민감정보면 복호화된 값 반환 */
	private Object resolveValue(String key, Object value) {
		if (isSecret(key) && value instanceof String text) {
			try {
				return CryptoUtil.decrypt(text);
			} catch (Exception e) {
				// 복호화 실패 시 암호문 그대로 반환 (예: 평문 저장된 경우)
				return value;
			}
		}
		return value;
	}

	private boolean isSecret(String key) {
		return key != null && key.startsWith(PREFIX_REQUIRE_ENCRYPT);
	}

}
