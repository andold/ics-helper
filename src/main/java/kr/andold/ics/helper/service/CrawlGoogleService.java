package kr.andold.ics.helper.service;

import java.io.File;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

import org.openqa.selenium.By;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import kr.andold.ics.helper.ApplicationContextProvider;
import kr.andold.utils.Utility;
import kr.andold.utils.job.STATUS;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class CrawlGoogleService {
	private static final String CONTACT_URL = "https://contacts.google.com/";
	private static final Duration DEFAULT_TIMEOUT_DURATION = Duration.ofSeconds(8);
	private static final Duration DEFAULT_TIMEOUT_DURATION_LONG = Duration.ofMinutes(1);
	private static final Duration UPLOAD_LOGIN_TIMEOUT_DURATION = Duration.ofMinutes(5);
	//	올린 파일 분석 결과가 나타날 때까지 #10
	private static final Duration PARSING_TIMEOUT_DURATION = Duration.ofMinutes(2);
	//	업로드 API 경로와 응답 대기 시간 #18
	private static final String UPLOAD_API_PATH = "/terran/contact/upload";
	private static final Duration UPLOAD_REQUEST_START_TIMEOUT_DURATION = Duration.ofSeconds(10);
	private static final Duration UPLOAD_RESPONSE_TIMEOUT_DURATION = Duration.ofMinutes(5);
	//	내보내기 파일이 다운로드 디렉토리에 생길 때까지 (32초로는 부족했다 #10)
	private static final Duration DOWNLOAD_TIMEOUT_DURATION = Duration.ofMinutes(3);
	//	구글 연락처 내보내기 파일 (다운로드 디렉토리 청소 대상 #9)
	public static final String DOWNLOAD_FILE_PATTERN = "contacts( \\([0-9]+\\))?\\.vcf";

	@Autowired private ChromeDriverUpload uploadBrowser;
	@Autowired private UploadServerAuth uploadServerAuth;
	@Autowired private ChromeDriverDownload downloadBrowser;

	@Getter
	private static String userContactUploadUrl;
	@Value("${user.contact.upload.url}")
	public void setUserContactUploadUrl(String value) {
		log.info("{} setUserContactUploadUrl(『{}』)", Utility.indentMiddle(), value);
		userContactUploadUrl = value;
	}

	public void crawlContact() {
		Executors.newSingleThreadExecutor().execute(new Runnable() {
			@Override
			public void run() {
				log.info("{} crawlContact()", Utility.indentStart());
				long started = System.currentTimeMillis();

				CrawlGoogleService that = (CrawlGoogleService) ApplicationContextProvider.getBean(CrawlGoogleService.class);
				that.main();

				log.info("{} crawlContact() - {}", Utility.indentEnd(), -1, Utility.toStringPastTimeReadable(started));
				return;
			}
		});
	}

	protected STATUS main() {
		log.info("{} main()", Utility.indentStart());

		String filename = download();
		if (filename == null || filename.isBlank()) {
			log.info("{} 『{}』 main()", Utility.indentEnd(), STATUS.ALEADY_DONE);
			return STATUS.ALEADY_DONE;
		}

		upload(filename);

		log.info("{} 『{}』 main()", Utility.indentEnd(), STATUS.ALEADY_DONE);
		return STATUS.ALEADY_DONE;
	}

	private int upload(String filename) {
		log.info("{} upload(『{}』)", Utility.indentStart(), filename);

		ChromeDriverWrapper driver = uploadBrowser.getDriver();
		driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION_LONG);
		String fullPath = new File(downloadBrowser.getDownloadDirectory(), filename).getPath();
		log.info("{} upload(『{}』) - 『{}』", Utility.indentMiddle(), filename, fullPath);
		try {
			Set<String> windowHandles = driver.getWindowHandles();
			String windowHandle = (String) windowHandles.toArray()[0];
			driver.switchTo().window(windowHandle);

			//	업로드 서버 API의 HTTP Basic 인증을 자동으로 처리한다 #12
			uploadServerAuth.prepare(driver, getUserContactUploadUrl());
			if (!navigateUpload(driver)) {
				throw new IllegalStateException("업로드 창을 열지 못했습니다: " + getUserContactUploadUrl());
			}

			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);

			//	파일선택	/html/body/div[3]/div/div/div[2]/form/div[1]/div/input
			By BY_XPATH_FILE_SELECT = By.xpath("//form//input[contains(@type,'file')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "파일선택", driver.getText(BY_XPATH_FILE_SELECT, Duration.ZERO));
			driver.presenceOfElementLocated(BY_XPATH_FILE_SELECT, DEFAULT_TIMEOUT_DURATION);
			driver.sendKeys(BY_XPATH_FILE_SELECT, fullPath);
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "파일선택", driver.getText(BY_XPATH_FILE_SELECT, Duration.ZERO));
			
			//	분석 완료를 알 수 있도록 업로드 API 응답을 감시한다 #18
			boolean watching = installUploadWatcher(driver);

			//	Submit	/html/body/div[3]/div/div/div[2]/form/div[3]/div/button
			By BY_XPATH_SUBMIT_BUTTON = By.xpath("//form//div/button[contains(text(),'Submit')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Submit", driver.getText(BY_XPATH_SUBMIT_BUTTON, Duration.ZERO));
			driver.presenceOfElementLocated(BY_XPATH_SUBMIT_BUTTON, DEFAULT_TIMEOUT_DURATION);
			driver.clickIfExist(BY_XPATH_SUBMIT_BUTTON);
			Utility.sleep(1000);
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Submit", driver.getText(BY_XPATH_SUBMIT_BUTTON, Duration.ZERO));

			//	올린 파일 분석중: 업로드 API 응답을 기다린다. 응답을 감시하지 못하면 이전 방식(결과 헤더 최대 2분 대기)으로 기다린다 #18
			Integer status = watching ? waitUntilUploadResponse(driver) : null;
			if (status == null) {
				waitUntilParsingDone(driver);
			} else if (status < 200 || status >= 300) {
				throw new IllegalStateException("연락처 업로드 API 응답 오류: " + status);
			}

			//	No Create Data!	/html/body/div[3]/div/div/div[2]/div/div[1]
			//	Create #4		/html/body/div[3]/div/div/div[2]/div/div[1]/h2/button
			By BY_XPATH_CREATE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[1]");
			By BY_XPATH_NO_CREATE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[contains(text(),'No Create Data!')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "No Create Data!", driver.getText(BY_XPATH_CREATE_DATA, Duration.ZERO));
			driver.waitUntilTextMatch(BY_XPATH_CREATE_DATA, "((No Create Data!)|(Create #[0-9]+))");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "No Create Data!", driver.getText(BY_XPATH_CREATE_DATA, Duration.ZERO));

			if (driver.isEmpty(BY_XPATH_NO_CREATE_DATA, 0)) {
				log.info("{} 생성합니다", Utility.indentMiddle());
				//	Select All And Do Batch	/html/body/div[3]/div/div/div[2]/div/div[1]/div/div/div[1]/div[1]/button[3]
				By BY_XPATH_CREATE_ALL_BATCH_BUTTON = By.xpath("/html/body/div[3]/div/div/div[2]/div/div[1]/div/div/div[1]/div[1]/button[contains(text(),'Select All And Do Batch')]");
				log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Select All And Do Batch", driver.getText(BY_XPATH_CREATE_ALL_BATCH_BUTTON, Duration.ZERO));
				driver.presenceOfElementLocated(BY_XPATH_CREATE_ALL_BATCH_BUTTON, DEFAULT_TIMEOUT_DURATION);
				driver.clickIfExist(BY_XPATH_CREATE_ALL_BATCH_BUTTON);
				log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Select All And Do Batch", driver.getText(BY_XPATH_CREATE_ALL_BATCH_BUTTON, Duration.ZERO));
			} else {
				log.info("{} 생성할게 없습니다", Utility.indentMiddle());
			}

			//	No Update Data!	/html/body/div[3]/div/div/div[2]/div/div[3]	/html/body/div[3]/div/div/div[2]/div/div[3]/h2/button
			By BY_XPATH_UPDATE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[3]");
			By BY_XPATH_NO_UPDATE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[contains(text(),'No Update Data!')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "No Update Data!", driver.getText(BY_XPATH_UPDATE_DATA, Duration.ZERO));
			driver.waitUntilTextMatch(BY_XPATH_UPDATE_DATA, "((No Update Data!)|(Update #[0-9]+))");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "No Update Data!", driver.getText(BY_XPATH_UPDATE_DATA, Duration.ZERO));
			if (driver.isEmpty(BY_XPATH_NO_UPDATE_DATA, 0)) {
				log.info("{} 수정해야 합니다", Utility.indentMiddle());
				//	Update #1	/html/body/div[3]/div/div/div[2]/div/div[3]/h2/button
				By BY_XPATH_UPDATE_BUTTON = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[3]/h2/button");
				log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Update #1", driver.getText(BY_XPATH_UPDATE_BUTTON, Duration.ZERO));
				driver.presenceOfElementLocated(BY_XPATH_UPDATE_BUTTON, DEFAULT_TIMEOUT_DURATION);
				driver.clickIfExist(BY_XPATH_UPDATE_BUTTON);
				log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Update #1", driver.getText(BY_XPATH_UPDATE_BUTTON, Duration.ZERO));
				
				//	Select All And Do Batch	/html/body/div[3]/div/div/div[2]/div/div[3]/div/div/div[1]/div[1]/button[3]
				By BY_XPATH_UPDATE_ALL_BATCH_BUTTON = By.xpath("/html/body/div[3]/div/div/div[2]/div/div[3]/div/div/div[1]/div[1]/button[contains(text(),'Select All And Do Batch')]");
				log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Select All And Do Batch", driver.getText(BY_XPATH_UPDATE_ALL_BATCH_BUTTON, Duration.ZERO));
				driver.presenceOfElementLocated(BY_XPATH_UPDATE_ALL_BATCH_BUTTON, DEFAULT_TIMEOUT_DURATION);
				driver.clickIfExist(BY_XPATH_UPDATE_ALL_BATCH_BUTTON);
				log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Select All And Do Batch", driver.getText(BY_XPATH_UPDATE_ALL_BATCH_BUTTON, Duration.ZERO));
			} else {
				log.info("{} 수정할게 없습니다", Utility.indentMiddle());
			}

			log.info("{} 잠시 쉬어 갑니다", Utility.indentMiddle());
			Utility.sleep(1000 * 2);

			return 0;
		} catch (Exception e) {
			log.error("Exception:: {}", e.getLocalizedMessage(), e);
		}
		
		File file = new File(fullPath);
		String text = Utility.extractStringFromText(file);
		int count = text.length();

		log.info("{} #{} - upload({}) - 『{}』", Utility.indentEnd(), count, filename, Utility.ellipsisEscape(text, 32, 32));
		return count;
	}

	//	페이지의 XMLHttpRequest를 감싸 업로드 API(/terran/contact/upload) 요청의 시작/끝을 window.__icsHelperUpload에 기록한다. #18
	//	연락처 웹앱에는 분석중 표시가 없어 화면만으로는 '분석 중'과 '변경 없음'을 구분할 수 없기 때문이다. (웹앱은 axios = XHR을 쓴다)
	private static final String UPLOAD_WATCHER_SCRIPT = """
			var path = arguments[0];
			window.__icsHelperUpload = { started: 0, done: 0, status: 0 };
			if (!window.__icsHelperUploadHooked) {
				window.__icsHelperUploadHooked = true;
				var open = XMLHttpRequest.prototype.open;
				var send = XMLHttpRequest.prototype.send;
				XMLHttpRequest.prototype.open = function(method, url) {
					this.__icsHelperUrl = String(url);
					return open.apply(this, arguments);
				};
				XMLHttpRequest.prototype.send = function() {
					var xhr = this;
					if (xhr.__icsHelperUrl && xhr.__icsHelperUrl.indexOf(path) >= 0) {
						window.__icsHelperUpload.started++;
						xhr.addEventListener('loadend', function() {
							window.__icsHelperUpload.status = xhr.status;
							window.__icsHelperUpload.done++;
						});
					}
					return send.apply(this, arguments);
				};
			}
			return true;
			""";

	private boolean installUploadWatcher(ChromeDriverWrapper driver) {
		try {
			boolean installed = Boolean.TRUE.equals(driver.executeScript(UPLOAD_WATCHER_SCRIPT, UPLOAD_API_PATH));
			log.info("{} installUploadWatcher(...) - 『{}』 {}", Utility.indentMiddle(), UPLOAD_API_PATH, installed);
			return installed;
		} catch (Exception e) {
			log.warn("{} installUploadWatcher(...) - 설치 실패 - {}", Utility.indentMiddle(), e.getLocalizedMessage());
			return false;
		}
	}

	/**
	 * 업로드 API 응답을 기다린다. #18
	 * @return 응답 HTTP status. 요청이 시작되지 않았거나 감시할 수 없으면 null (호출한 쪽에서 이전 방식으로 기다린다)
	 */
	private Integer waitUntilUploadResponse(ChromeDriverWrapper driver) {
		log.info("{} waitUntilUploadResponse(...)", Utility.indentStart());
		long started = System.currentTimeMillis();

		while (System.currentTimeMillis() - started < UPLOAD_RESPONSE_TIMEOUT_DURATION.toMillis()) {
			Map<?, ?> state;
			try {
				state = (Map<?, ?>) driver.executeScript("return window.__icsHelperUpload || null;");
			} catch (Exception e) {
				log.warn("{} null waitUntilUploadResponse(...) - 상태 확인 실패 - {}", Utility.indentEnd(), e.getLocalizedMessage());
				return null;
			}
			if (state == null) {
				log.warn("{} null waitUntilUploadResponse(...) - 감시가 사라짐(페이지 이동?)", Utility.indentEnd());
				return null;
			}

			long requested = ((Number) state.get("started")).longValue();
			long done = ((Number) state.get("done")).longValue();
			if (done > 0) {
				int status = ((Number) state.get("status")).intValue();
				//	응답을 받은 뒤 결과 패널이 다시 그려질 시간을 준다
				Utility.sleep(1000);
				log.info("{} 『{}』 waitUntilUploadResponse(...) - {}", Utility.indentEnd(), status, Utility.toStringPastTimeReadable(started));
				return status;
			}
			if (requested == 0 && System.currentTimeMillis() - started > UPLOAD_REQUEST_START_TIMEOUT_DURATION.toMillis()) {
				log.warn("{} null waitUntilUploadResponse(...) - 업로드 요청이 시작되지 않음 - {}", Utility.indentEnd(), Utility.toStringPastTimeReadable(started));
				return null;
			}
			Utility.sleep(500);
		}

		log.warn("{} null waitUntilUploadResponse(...) - 시간 초과 - {}", Utility.indentEnd(), Utility.toStringPastTimeReadable(started));
		return null;
	}

	//	연락처 웹앱에는 분석중 표시가 없고, 분석 중에도 결과가 비어 'No Create Data!' 등이 보인다.
	//	그래서 결과 헤더(Create #N, Update #N 등)가 나타날 때까지 기다리고, 끝내 없으면 변경 없음으로 본다. #10
	//	(이전에는 결과 패널이 아직 없을 때 '표시 안 됨'을 '분석 끝'으로 오인해 바로 빠져나왔다)
	private boolean waitUntilParsingDone(ChromeDriverWrapper driver) {
		log.info("{} waitUntilParsingDone(...)", Utility.indentStart());
		long started = System.currentTimeMillis();

		By BY_XPATH_RESULT_HEADER = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]//h2/button[contains(text(),'#')]");
		driver.manage().timeouts().implicitlyWait(Duration.ZERO);
		try {
			while (System.currentTimeMillis() - started < PARSING_TIMEOUT_DURATION.toMillis()) {
				if (!driver.findElements(BY_XPATH_RESULT_HEADER).isEmpty()) {
					log.info("{} true waitUntilParsingDone(...) - 『{}』 - {}", Utility.indentEnd(), driver.getText(BY_XPATH_RESULT_HEADER, Duration.ZERO), Utility.toStringPastTimeReadable(started));
					return true;
				}
				Utility.sleep(1000);
			}
		} finally {
			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);
		}

		log.info("{} false waitUntilParsingDone(...) - 변경 결과 없음 - {}", Utility.indentEnd(), Utility.toStringPastTimeReadable(started));
		return false;
	}

	//	'올리기'를 클릭해 파일선택 input이 나타날 때까지 반복한다.
	//	로그인 창이 뜨면 로그인이 끝날 때까지 기다렸다가 '올리기'를 다시 클릭한다. #6
	private boolean navigateUpload(ChromeDriverWrapper driver) {
		log.info("{} navigateUpload(...)", Utility.indentStart());
		long started = System.currentTimeMillis();

		String url = getUserContactUploadUrl();
		//	올리기	//*[@id="root"]/div/div[1]/div[3]/div/button[3]
		By BY_XPATH_UPLOAD_BUTTON = By.xpath("//*[@id='root']//div[contains(@class,'col-auto')]/div/button[contains(text(),'올리기')]");
		//	파일선택	/html/body/div[3]/div/div/div[2]/form/div[1]/div/input
		By BY_XPATH_FILE_SELECT = By.xpath("//form//input[contains(@type,'file')]");
		//	로그인 창
		By BY_XPATH_PASSWORD = By.xpath("//input[contains(@type,'password')]");

		driver.manage().timeouts().implicitlyWait(Duration.ZERO);
		driver.get(url);

		long offPageSince = 0;
		while (System.currentTimeMillis() - started < UPLOAD_LOGIN_TIMEOUT_DURATION.toMillis()) {
			if (!driver.findElements(BY_XPATH_PASSWORD).isEmpty()) {
				log.info("{} navigateUpload(...) - 로그인 대기중 - 『{}』", Utility.indentMiddle(), driver.getCurrentUrl());
				offPageSince = 0;
				Utility.sleep(1000);
				continue;
			}

			if (!driver.getCurrentUrl().startsWith(url)) {
				//	로그인 후 업로드 페이지로 돌아오지 않으면 직접 이동한다
				if (offPageSince == 0) {
					offPageSince = System.currentTimeMillis();
				}
				if (System.currentTimeMillis() - offPageSince < DEFAULT_TIMEOUT_DURATION.toMillis()) {
					log.info("{} navigateUpload(...) - 업로드 페이지 밖 - 『{}』", Utility.indentMiddle(), driver.getCurrentUrl());
					Utility.sleep(1000);
					continue;
				}
				driver.get(url);
			}
			offPageSince = 0;

			log.debug("{} navigateUpload(...) - 『{}』『{}』", Utility.indentMiddle(), "올리기", driver.getText(BY_XPATH_UPLOAD_BUTTON, Duration.ZERO));
			if (driver.waitUntilExist(BY_XPATH_UPLOAD_BUTTON, true, DEFAULT_TIMEOUT_DURATION)) {
				driver.clickIfExist(BY_XPATH_UPLOAD_BUTTON);
			}

			log.debug("{} navigateUpload(...) - 『{}』『{}』", Utility.indentMiddle(), "파일선택", driver.getText(BY_XPATH_FILE_SELECT, Duration.ZERO));
			if (driver.waitUntilExist(BY_XPATH_FILE_SELECT, true, DEFAULT_TIMEOUT_DURATION)) {
				log.info("{} true - navigateUpload(...) - {}", Utility.indentEnd(), Utility.toStringPastTimeReadable(started));
				return true;
			}
		}

		log.warn("{} false - navigateUpload(...) - {}", Utility.indentEnd(), Utility.toStringPastTimeReadable(started));
		return false;
	}

	private String download() {
		log.info("{} download()", Utility.indentStart());

		ChromeDriverWrapper driver = downloadBrowser.getDriver();
		driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION_LONG);
		driver.get(CONTACT_URL);
		driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);
		driver.switchTo().defaultContent();

		// 내보내기	//*[@id="yDmH0d"]/c-wiz[2]/div/div[1]/div[2]/div[3]/div/div[1]/div[1]/div[2]/div/div[6]/span[2]/button/div
		By BY_XPATH_DOWNLOAD = By.xpath("//*[@id='yDmH0d']//button[contains(@aria-label,'내보내기')]");
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "내보내기", driver.getText(BY_XPATH_DOWNLOAD, Duration.ZERO));
		driver.elementToBeClickable(BY_XPATH_DOWNLOAD);
		driver.clickIfExist(BY_XPATH_DOWNLOAD);
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "내보내기", driver.getText(BY_XPATH_DOWNLOAD, Duration.ZERO));

		// Android 또는 iOS용 vCard	//*[@id="yDmH0d"]/div[4]/div[2]/div/div[1]/div/div[3]/div[2]/div[3]/label
		By BY_XPATH_VCF = By.xpath("//*[@id='yDmH0d']//label[contains(text(),'vCard')]");
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "vCard", driver.getText(BY_XPATH_VCF, Duration.ZERO));
		driver.elementToBeClickable(BY_XPATH_VCF);
		driver.clickIfExist(BY_XPATH_VCF);
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "vCard", driver.getText(BY_XPATH_VCF, Duration.ZERO));
		
		Set<String> donwloadFiles = donwloadFiles(null);
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "donwloadFiles", donwloadFiles);

		// 내보내기	//*[@id="yDmH0d"]/div[4]/div[2]/div/div[2]/div[2]/button/span[5]
		By BY_XPATH_POPUP_DOWNLOAD = By.xpath("//*[@id='yDmH0d']//button/span[contains(text(),'내보내기')]");
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "내보내기", driver.getText(BY_XPATH_POPUP_DOWNLOAD, Duration.ZERO));
		driver.elementToBeClickable(BY_XPATH_POPUP_DOWNLOAD);
		driver.clickIfExist(BY_XPATH_POPUP_DOWNLOAD);
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "내보내기", driver.getText(BY_XPATH_POPUP_DOWNLOAD, Duration.ZERO));
		
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "current window", driver.getWindowHandle());
		String filename = waitUntilDownloadComplete(donwloadFiles);
		log.debug("{} download() - 『{}』 『{}』", Utility.indentMiddle(), "filename", filename);

		log.info("{} 『{}』 download()", Utility.indentEnd(), filename);
		return filename;
	}

	private Set<String> donwloadFiles(Set<String> setPrevious) {
		log.trace("{} donwloadFiles({})", Utility.indentStart(), setPrevious);
		File fileLocation = downloadBrowser.getDownloadDirectory();

		// Get the list of files in the directory
		File[] files = fileLocation.listFiles();
		if (setPrevious == null) {
			Set<String> set = new LinkedHashSet<>();
			for (File file : files) {
				set.add(file.getName());
			}

			log.trace("{} {} - donwloadFiles({})", Utility.indentEnd(), set, setPrevious);
			return set;
		}

		Set<String> set = new LinkedHashSet<>();
		for (File file : files) {
			if (setPrevious.contains(file.getName())) {
				continue;
			}
			
			set.add(file.getName());
		}

		log.trace("{} {} - donwloadFiles({})", Utility.indentEnd(), set, setPrevious);
		return set;
	}

	private String waitUntilDownloadComplete(Set<String> donwloadFiles) {
		log.info("{} waitUntilDownloadComplete(『{}』)", Utility.indentStart(), donwloadFiles);
		for (long cx = 0, max = DOWNLOAD_TIMEOUT_DURATION.toSeconds(); cx < max; cx++) {
			Set<String> neo  = donwloadFiles(donwloadFiles);

			for (String filename : neo) {
				if (filename.matches(DOWNLOAD_FILE_PATTERN)) {
					log.info("{} 『{}』 waitUntilDownloadComplete(『{}』)", Utility.indentEnd(), filename, donwloadFiles);
					return filename;
				}
			}
			
			Utility.sleep(1000);
		}
		
		log.info("{} 『{}』 waitUntilDownloadComplete(『{}』)", Utility.indentEnd(), "", donwloadFiles);
		return "";
	}

}
