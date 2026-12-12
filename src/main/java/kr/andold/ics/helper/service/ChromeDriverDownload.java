package kr.andold.ics.helper.service;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import org.openqa.selenium.PageLoadStrategy;
import org.openqa.selenium.chrome.ChromeOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kr.andold.utils.Utility;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * 다운로드 전용 창: 네이버 캘린더(.ics), 구글 연락처(vCard) 내보내기에 사용한다.
 * 프로필(-client)에 네이버/구글 로그인 상태가 유지된다.
 */
@Slf4j
@Service
public class ChromeDriverDownload {
	private static final boolean fHeadless = false;

	@Getter private ChromeDriverWrapper driver;

	@Getter
	private static String userSeleniumWebdriverChromeDriver;
	@Value("${user.selenium.webdriver.chrome.driver:}")
	public void setUserSeleniumWebdriverChromeDriver(String value) {
		log.info("{} setUserSeleniumWebdriverChromeDriver(『{}』)", Utility.indentMiddle(), value);
		userSeleniumWebdriverChromeDriver = value;
	}

	@Getter
	private static String userSeleniumUserDataDir;
	@Value("${user.selenium.user.data.dir}")
	public void setUserSeleniumUserDataDir(String value) {
		log.info("{} setUserSeleniumUserDataDir(『{}』)", Utility.indentMiddle(), value);
		userSeleniumUserDataDir = value;
	}

	//	앱 전용 다운로드 경로. 사용자의 ~/Downloads를 건드리지 않는다. #13
	private static String userDownloadDir;
	@Value("${user.download.dir:${logging.file.path:C:/logs/ics-helper}/download}")
	public void setUserDownloadDir(String value) {
		log.info("{} setUserDownloadDir(『{}』)", Utility.indentMiddle(), value);
		userDownloadDir = value;
	}

	/** 다운로드 창이 내보낸 파일을 저장하는 앱 전용 디렉토리. 없으면 만든다. */
	public File getDownloadDirectory() {
		File directory = new File(userDownloadDir).getAbsoluteFile();
		if (!directory.isDirectory() && !directory.mkdirs()) {
			log.warn("{} getDownloadDirectory() - 디렉토리 생성 실패 - 『{}』", Utility.indentMiddle(), directory);
		}
		return directory;
	}

	@PostConstruct
	public void postConstruct() {
		log.info("{} postConstruct()", Utility.indentStart());

		//	경로 미지정 시 Selenium Manager가 설치된 Chrome 버전에 맞는 드라이버를 자동으로 받는다
		if (getUserSeleniumWebdriverChromeDriver() != null && !getUserSeleniumWebdriverChromeDriver().isBlank()) {
			System.setProperty("webdriver.chrome.driver", getUserSeleniumWebdriverChromeDriver());
		}
		ChromeOptions chromeOptions = new ChromeOptions();
		chromeOptions.addArguments("--disable-blink-features=AutomationControlled");
		chromeOptions.addArguments("--disable-dev-shm-usage");
		chromeOptions.addArguments("--disable-infobars");
		if (fHeadless) {
			chromeOptions.addArguments("--headless");
		}
		chromeOptions.addArguments("--remote-allow-origins=*");
		chromeOptions.addArguments(String.format("--user-data-dir=%s-client", getUserSeleniumUserDataDir()));
		//	내려받기를 묻지 않고 앱 전용 경로에 저장한다 #13
		Map<String, Object> prefs = new HashMap<>();
		prefs.put("download.default_directory", getDownloadDirectory().getPath());
		prefs.put("download.prompt_for_download", false);
		prefs.put("download.directory_upgrade", true);
		chromeOptions.setExperimentalOption("prefs", prefs);
		chromeOptions.setPageLoadStrategy(PageLoadStrategy.NONE);
		driver = new ChromeDriverWrapper(chromeOptions);
		driver.placeByScreen(5, 0, 7, 9);

		log.info("{} postConstruct()", Utility.indentEnd());
	}

	@PreDestroy
	public void preDestroy() {
		driver.quit();
	}

}
