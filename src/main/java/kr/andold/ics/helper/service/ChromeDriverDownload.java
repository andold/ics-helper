package kr.andold.ics.helper.service;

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
