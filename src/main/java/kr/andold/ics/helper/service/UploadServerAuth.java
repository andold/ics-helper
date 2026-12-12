package kr.andold.ics.helper.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JTextField;

import org.openqa.selenium.UsernameAndPassword;
import org.springframework.stereotype.Service;

import kr.andold.utils.Utility;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 업로드 서버 로그인 처리. #12
 * 업로드 페이지(/ics/, /contact/)는 인증 없이 열리지만, 페이지가 호출하는 API(/terran/...)는 Apache HTTP Basic 인증을 요구한다.
 * 그래서 업로드 중에 Chrome 자체 로그인 대화상자가 떠 사용자가 직접 입력해야 했다.
 * household-helper(ServerCrawler)처럼 아이디/암호를 ConfigService에 암호화해 두고, 틀리면 대화상자로 다시 묻는다.
 * 브라우저에는 Selenium HasAuthentication으로 등록해, API 호출의 인증 요구에 자동으로 응답한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UploadServerAuth {
	private static final int MAX_TRY = 3;
	private static final Duration PROBE_TIMEOUT_DURATION = Duration.ofSeconds(10);
	//	업로드 페이지 경로 앞에 붙이면 해당 웹앱 API 경로가 된다: /ics/ → /terran/ics/
	private static final String API_PREFIX = "/terran";

	private final ConfigService configService;
	private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(PROBE_TIMEOUT_DURATION).build();
	private final Set<ChromeDriverWrapper> registered = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

	/**
	 * 업로드 서버 아이디/암호를 확인(없거나 틀리면 입력받음)하고 브라우저에 등록한다.
	 *
	 * @param driver 업로드 창
	 * @param uploadUrl 업로드 페이지 URL (예: http://andold.iptime.org/ics/)
	 * @return 확인된 인증 정보로 등록했으면 true
	 */
	public boolean prepare(ChromeDriverWrapper driver, String uploadUrl) {
		log.info("{} prepare(..., 『{}』)", Utility.indentStart(), uploadUrl);

		URI upload = URI.create(uploadUrl);
		URI probe = upload.resolve(API_PREFIX + upload.getPath());
		boolean verified = verify(probe);

		//	틀린 아이디/암호를 등록하면 인증 요구에 계속 틀린 값으로 응답하게 되므로, 확인된 경우에만 등록한다.
		//	확인되지 않으면 이전처럼 Chrome 로그인 대화상자에서 직접 입력한다.
		if (verified && registered.add(driver)) {
			String host = upload.getHost();
			//	아이디/암호는 요청 때마다 설정에서 읽으므로, 나중에 다시 입력받아도 반영된다
			driver.register(uri -> host.equalsIgnoreCase(uri.getHost()),
					() -> new UsernameAndPassword(configService.getString(ConfigService.KEY_SERVER_ID), configService.getString(ConfigService.KEY_SERVER_PASSWORD)));
			log.info("{} prepare(...) - 브라우저에 인증 등록 - 『{}』", Utility.indentMiddle(), host);
		}

		log.info("{} {} prepare(..., 『{}』)", Utility.indentEnd(), verified, uploadUrl);
		return verified;
	}

	//	보호된 API 경로에 인증 정보를 보내 401이 아니면 맞는 것으로 본다. 없거나 틀리면 다시 입력받는다.
	private boolean verify(URI probe) {
		for (int cx = 0; cx < MAX_TRY; cx++) {
			String id = configService.getString(ConfigService.KEY_SERVER_ID);
			String password = configService.getString(ConfigService.KEY_SERVER_PASSWORD);
			if (id.isBlank() || password.isBlank()) {
				log.info("{} verify(『{}』) #{} - 아이디/암호 없음", Utility.indentMiddle(), probe, cx);
				if (!refreshIdPassword()) {
					return false;
				}
				continue;
			}

			int status = status(probe, id, password);
			if (status == 401) {
				log.info("{} verify(『{}』) #{} - 인증 실패(401) - 『{}』", Utility.indentMiddle(), probe, cx, id);
				if (!refreshIdPassword()) {
					return false;
				}
				continue;
			}
			if (status < 0) {
				//	서버에 닿지 않으면 판단할 수 없으므로 저장된 값으로 진행한다
				log.warn("{} verify(『{}』) #{} - 서버 확인 불가, 저장된 아이디/암호로 진행", Utility.indentMiddle(), probe, cx);
				return false;
			}

			log.info("{} verify(『{}』) #{} - 인증 확인 - 『{}』『{}』", Utility.indentMiddle(), probe, cx, id, status);
			return true;
		}

		log.warn("{} verify(『{}』) - {}회 시도했지만 인증 실패", Utility.indentMiddle(), probe, MAX_TRY);
		return false;
	}

	private int status(URI probe, String id, String password) {
		String auth = Base64.getEncoder().encodeToString(String.format("%s:%s", id, password).getBytes(StandardCharsets.UTF_8));
		HttpRequest request = HttpRequest.newBuilder(probe)
				.timeout(PROBE_TIMEOUT_DURATION)
				.header("Authorization", "Basic " + auth)
				.GET()
				.build();
		try {
			return httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
		} catch (Exception e) {
			log.warn("{} status(『{}』) - {}", Utility.indentMiddle(), probe, e.getLocalizedMessage());
			return -1;
		}
	}

	//	household-helper ServerCrawler.refreshIdPassword 방식. 취소하면 false
	private boolean refreshIdPassword() {
		JTextField idField = new JTextField(configService.getString(ConfigService.KEY_SERVER_ID));
		if (JOptionPane.showConfirmDialog(null, idField, "업로드 서버 아이디", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
			log.info("{} refreshIdPassword() - 아이디 입력 취소", Utility.indentMiddle());
			return false;
		}
		JPasswordField passwordField = new JPasswordField(configService.getString(ConfigService.KEY_SERVER_PASSWORD));
		if (JOptionPane.showConfirmDialog(null, passwordField, "업로드 서버 암호", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
			log.info("{} refreshIdPassword() - 암호 입력 취소", Utility.indentMiddle());
			return false;
		}

		configService.update(ConfigService.KEY_SERVER_ID, idField.getText());
		configService.update(ConfigService.KEY_SERVER_PASSWORD, new String(passwordField.getPassword()));
		log.info("{} refreshIdPassword() - 저장 - 『{}』『******』", Utility.indentMiddle(), idField.getText());
		return true;
	}

}
