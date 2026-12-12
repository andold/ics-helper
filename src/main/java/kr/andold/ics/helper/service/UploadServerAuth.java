package kr.andold.ics.helper.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JTextField;

import org.springframework.stereotype.Service;

import kr.andold.utils.Utility;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 업로드 서버 로그인 처리. #12
 * 업로드 페이지(/ics/, /contact/)는 인증 없이 열리지만, 페이지가 호출하는 API(/terran/...)는 Apache HTTP Basic 인증을 요구한다.
 * 그래서 업로드 중에 Chrome 자체 로그인 대화상자가 떠 사용자가 직접 입력해야 했다.
 * household-helper(ServerCrawler)처럼 아이디/암호를 ConfigService에 암호화해 두고, 틀리면 대화상자로 다시 묻는다.
 * 브라우저에서는 http://id:pw@host/... 로 보호된 경로를 한 번 열어 인증해 둔다(household-helper 방식).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UploadServerAuth {
	private static final int MAX_TRY = 3;
	private static final int PAUSE_MILLIS = 300;
	private static final Duration PROBE_TIMEOUT_DURATION = Duration.ofSeconds(10);
	//	업로드 페이지 경로 앞에 붙이면 해당 웹앱 API 경로가 된다: /ics/ → /terran/ics/
	private static final String API_PREFIX = "/terran";

	private final ConfigService configService;
	private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(PROBE_TIMEOUT_DURATION).build();

	/**
	 * 업로드 서버 아이디/암호를 확인(없거나 틀리면 입력받음)하고 브라우저에 등록한다.
	 *
	 * @param driver 업로드 창
	 * @param uploadUrl 업로드 페이지 URL (예: http://andold.iptime.org/ics/)
	 * @return 확인된 인증 정보로 등록했으면 true
	 */
	public boolean prepare(ChromeDriverWrapper driver, String uploadUrl) {
		log.info("{} prepare(..., 『{}』)", Utility.indentStart(), uploadUrl);

		boolean verified = false;
		//	인증 준비가 실패해도 업로드는 계속해야 한다. 예외가 밖으로 나가면 업로드 페이지로 이동조차 하지 않는다. #16
		try {
			URI upload = URI.create(uploadUrl);
			URI probe = upload.resolve(API_PREFIX + upload.getPath());
			verified = verify(probe);

			//	틀린 아이디/암호로 열면 Chrome 로그인 대화상자가 떠 창이 멈추므로, 확인된 경우에만 연다.
			//	확인되지 않으면 이전처럼 Chrome 로그인 대화상자에서 직접 입력한다.
			if (verified) {
				//	household-helper(ServerCrawler.getUrlAndLogin)처럼 http://id:pw@host/... 로 보호된 경로를 한 번 연다.
				//	Chrome은 이 인증 정보를 같은 realm에 기억해 두고, 이후 업로드 페이지의 API 호출에서 인증을 요구받으면 자동으로 쓴다.
				//	(Selenium HasAuthentication은 CDP가 필요한데, Selenium 버전이 설치된 Chrome의 CDP를 지원하지 않으면 동작하지 않는다)
				driver.get(withCredentials(probe));
				//	PageLoadStrategy.NONE이라 get()이 바로 돌아온다. 다음 이동(업로드 페이지)이 인증 요청을 끊지 않도록 로드 완료를 기다린다
				boolean loaded = waitUntilLoaded(driver, probe);
				log.info("{} prepare(...) - 브라우저 인증 - 『{}』 로드:{}", Utility.indentMiddle(), probe, loaded);
			}
		} catch (Exception e) {
			log.warn("{} prepare(...) - 인증 준비 실패, Chrome 로그인 대화상자로 진행 - {}", Utility.indentMiddle(), e.getLocalizedMessage(), e);
			verified = false;
		}

		log.info("{} {} prepare(..., 『{}』)", Utility.indentEnd(), verified, uploadUrl);
		return verified;
	}

	private boolean waitUntilLoaded(ChromeDriverWrapper driver, URI probe) {
		long started = System.currentTimeMillis();
		while (System.currentTimeMillis() - started < PROBE_TIMEOUT_DURATION.toMillis()) {
			try {
				//	Chrome은 주소에서 id:pw@를 지우므로 경로로 비교한다
				if (driver.getCurrentUrl().contains(probe.getRawPath()) && "complete".equals(driver.executeScript("return document.readyState"))) {
					return true;
				}
			} catch (Exception e) {
				log.debug("{} waitUntilLoaded(...) - {}", Utility.indentMiddle(), e.getLocalizedMessage());
			}
			Utility.sleep(PAUSE_MILLIS);
		}
		return false;
	}

	private String withCredentials(URI uri) {
		String userInfo = String.format("%s:%s", encode(configService.getString(ConfigService.KEY_SERVER_ID)), encode(configService.getString(ConfigService.KEY_SERVER_PASSWORD)));
		return String.format("%s://%s@%s%s", uri.getScheme(), userInfo, uri.getRawAuthority(), uri.getRawPath());
	}

	//	아이디/암호에 @, :, / 등이 있어도 URL이 깨지지 않게 퍼센트 인코딩한다
	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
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
