package kr.andold.ics.helper.service;

import java.io.File;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executors;

import org.openqa.selenium.By;
import org.openqa.selenium.Rectangle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import kr.andold.utils.Utility;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class CrawlNaverService {
	public static final String DOWNLOAD_URL = "https://calendar.naver.com/";

	private static final Duration DEFAULT_TIMEOUT_DURATION = Duration.ofSeconds(4);
	private static final Duration DEFAULT_TIMEOUT_DURATION_LONG = Duration.ofMinutes(5);
	private static final Duration UPLOAD_LOGIN_TIMEOUT_DURATION = Duration.ofMinutes(5);
	//	올린 파일/중복제거 분석: 진행 표시가 나타나기까지, 끝나기까지 (60초로는 부족했다 #10)
	private static final Duration PROGRESS_APPEAR_TIMEOUT_DURATION = Duration.ofSeconds(10);
	private static final Duration PROGRESS_DONE_TIMEOUT_DURATION = Duration.ofMinutes(5);
	//	내보내기 파일이 다운로드 디렉토리에 생길 때까지 #10
	private static final Duration DOWNLOAD_TIMEOUT_DURATION = Duration.ofMinutes(3);
	//	내보내기 메뉴 진입: 마우스 오버부터 다시 시도하는 횟수, 메뉴/팝업 대기 #11
	private static final int EXPORT_MENU_MAX_TRY = 5;
	private static final Duration EXPORT_MENU_TIMEOUT_DURATION = Duration.ofSeconds(4);
	private static final Duration EXPORT_POPUP_TIMEOUT_DURATION = Duration.ofSeconds(10);
	//	'취소' 후 팝업이 스스로 닫히기를 기다리는 시간. 지나도 남아 있으면 직접 닫는다 #17
	private static final Duration POPUP_CLOSE_WAIT_DURATION = Duration.ofSeconds(2);
	private static final int PAUSE_MILLIS = 500;
	//	네이버 캘린더 내보내기 파일 (다운로드 디렉토리 청소 대상 #9)
	public static final String DOWNLOAD_FILE_PATTERN = "Calendar_andold_[0-9\\-]+\\.ics";
	private static final Integer VCALENDAR_ID = 1028;

	@Autowired private ChromeDriverDownload downloadBrowser;
	@Autowired private ChromeDriverUpload uploadBrowser;
	@Autowired private UploadServerAuth uploadServerAuth;

	@Getter
	private static String userUploadUrl;
	@Value("${user.upload.url:http://dev.andold.kr/ics/}")
	public void setUserUploadUrl(String value) {
		log.info("{} setUserUploadUrl(『{}』)", Utility.indentMiddle(), value);
		userUploadUrl = value;
	}

	public void crawlIcs() {
		Executors.newSingleThreadExecutor().execute(new Runnable() {
			@Override
			public void run() {
				log.info("{} crawlIcs()", Utility.indentStart());
				long started = System.currentTimeMillis();

				int count = 0;
				count = crawlCalendar("개인");
				count += crawlCalendar("집안일");
				count += crawlCalendar("공용");
				count += deduplicate();

				log.info("{} crawlIcs() - {}", Utility.indentEnd(), count, Utility.toStringPastTimeReadable(started));
				return;
			}
		});
	}

	protected int deduplicate() {
		log.info("{} deduplicate()", Utility.indentStart());
		ChromeDriverWrapper driver = uploadBrowser.getDriver();
		try {
			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);

			//	중복제거	/html/body/div[3]/div/div/div[1]/div/button
			By BY_XPATH_DEDUPLICATE = By.xpath("/html/body/div[3]/div/div/div[1]/div/button[contains(text(),'중복제거')]");
			log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "중복제거", driver.getText(BY_XPATH_DEDUPLICATE, Duration.ZERO));
			driver.presenceOfElementLocated(BY_XPATH_DEDUPLICATE, DEFAULT_TIMEOUT_DURATION);
			driver.clickIfExist(BY_XPATH_DEDUPLICATE);
			log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "중복제거", driver.getText(BY_XPATH_DEDUPLICATE, Duration.ZERO));

			//	/html/body/div[3]/div/div/div[1]/div/div
			//	<div title="중복제거 분석중" class="ms-0 me-1 align-middle spinner-grow text-warning"></div>
			By BY_XPATH_PROGRESS = By.xpath("//div[contains(@title,'중복제거 분석중')]");
			log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "중복제거 분석중", driver.getText(BY_XPATH_PROGRESS, Duration.ZERO));
			driver.waitUntilProgressDone(BY_XPATH_PROGRESS, PROGRESS_APPEAR_TIMEOUT_DURATION, PROGRESS_DONE_TIMEOUT_DURATION);
			log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "중복제거 분석중", driver.getText(BY_XPATH_PROGRESS, Duration.ZERO));

			//	No Remove Data!
			By BY_XPATH_REMOVE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[2]");
			By BY_XPATH_NO_REMOVE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[contains(text(),'No Remove Data!')]");
			log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "No Remove Data!", driver.getText(BY_XPATH_REMOVE_DATA, Duration.ZERO));
			driver.waitUntilTextMatch(BY_XPATH_REMOVE_DATA, "((No Remove Data!)|(Remove #[0-9]+))");
			log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "No Remove Data!", driver.getText(BY_XPATH_REMOVE_DATA, Duration.ZERO));
			if (driver.isEmpty(BY_XPATH_NO_REMOVE_DATA, 0)) {
				log.info("{} 제거해야 합니다", Utility.indentMiddle());
				//	Remove #1	/html/body/div[3]/div/div/div[2]/div/div[3]/h2/button
				By BY_XPATH_REMOVE_BUTTON = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[2]/h2/button");
				log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "Remove #1", driver.getText(BY_XPATH_REMOVE_BUTTON, Duration.ZERO));
				driver.presenceOfElementLocated(BY_XPATH_REMOVE_BUTTON, DEFAULT_TIMEOUT_DURATION);
				driver.clickIfExist(BY_XPATH_REMOVE_BUTTON);
				log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "Remove #1", driver.getText(BY_XPATH_REMOVE_BUTTON, Duration.ZERO));
				
				//	Select All And Do Batch	- Remove 영역(accordion의 2번째)의 버튼. #14
				//	(이전에는 Update 영역(div[3]) 경로를 가리켜 찾지 못했다)
				By BY_XPATH_REMOVE_ALL_BATCH_BUTTON = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[2]//button[contains(text(),'Select All And Do Batch')]");
				log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "Select All And Do Batch", driver.getText(BY_XPATH_REMOVE_ALL_BATCH_BUTTON, Duration.ZERO));
				//	Remove 헤더를 눌러 펼쳐진 뒤에야 버튼이 보인다
				if (!driver.waitUntilIsDisplayed(BY_XPATH_REMOVE_ALL_BATCH_BUTTON, true, DEFAULT_TIMEOUT_DURATION)) {
					throw new IllegalStateException("중복제거 'Select All And Do Batch' 버튼을 찾지 못했습니다");
				}
				driver.clickIfExist(BY_XPATH_REMOVE_ALL_BATCH_BUTTON);
				log.info("{} deduplicate() - 『{}』 클릭", Utility.indentMiddle(), driver.getText(BY_XPATH_REMOVE_BUTTON, Duration.ZERO));
				log.debug("{} deduplicate() - 『{}』『{}』", Utility.indentMiddle(), "Select All And Do Batch", driver.getText(BY_XPATH_REMOVE_ALL_BATCH_BUTTON, Duration.ZERO));
				//	일괄 삭제 요청이 끝나기 전에 다음 작업으로 넘어가지 않도록 잠시 기다린다
				Utility.sleep(1000 * 2);
			} else {
				log.info("{} 제거할게 없습니다", Utility.indentMiddle());
			}

			log.info("{} 『{}』 deduplicate() - {}", Utility.indentEnd(), 0);
			return 0;
		} catch (Exception e) {
			log.error("Exception:: {}", e.getLocalizedMessage(), e);
		}
		
		log.info("{} {} deduplicate()", Utility.indentEnd(), 0);
		return 0;
	}

	protected int crawlCalendar(String calendar) {
		log.info("{} crawlHousehold()", Utility.indentStart());

		String filename = download(calendar);
		if (filename == null || filename.isBlank()) {
			log.info("{} 『#0』 crawlHousehold()", Utility.indentEnd());
			return 0;
		}

		int count = upload(filename);

		log.info("{} 『#{}』 crawlHousehold()", Utility.indentEnd(), count);
		return count;
	}

	private String download(String calendar) {
		log.info("{} download(『{}』)", Utility.indentStart(), calendar);
		long started = System.currentTimeMillis();
		ChromeDriverWrapper driver = downloadBrowser.getDriver();
		String mainWindowHandle = null;

		try {
			mainWindowHandle = driver.getWindowHandle();
			//	이전 실행에서 남은 팝업이 있으면 먼저 닫는다 #17
			closeOtherWindows(driver, mainWindowHandle);

			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION_LONG);
			driver.get(DOWNLOAD_URL);
			
			//	개인	//*[@id="calendar_list_container"]/div[2]/ul/li[4]/a[2]/text()
			By BY_XPATH_FOOTER = By.xpath("//*[@id='footer']");
			driver.presenceOfElementLocated(BY_XPATH_FOOTER, DEFAULT_TIMEOUT_DURATION_LONG);
			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);

			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "mainWindowHandle", mainWindowHandle);

			Set<String> beforeWindowHandles = driver.getWindowHandles();
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "beforeWindowHandles", beforeWindowHandles);

			//	팝업을 네이버 창 안쪽으로 옮기기 위해 네이버 창 영역을 기억해 둔다 #15
			Rectangle mainWindowRect = new Rectangle(driver.manage().window().getPosition(), driver.manage().window().getSize());

			String popup = openExportPopup(driver, calendar, beforeWindowHandles);
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "popup", popup);
			if (popup == null) {
				throw new IllegalStateException("내보내기 창을 열지 못했습니다: " + calendar);
			}
			driver.switchTo().window(popup);
			//	팝업이 화면 왼쪽 위에 떠 보이지 않으므로 네이버 창 가운데로 옮긴다 #15
			driver.placeInside(mainWindowRect);

			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);
	
			//	취소	//*[@id="footer"]/button[3]
			By BY_XPATH_CANCEL = By.xpath("//div[@id='export']/div[@id='footer']/button[contains(text(),'취소')]");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "취소", driver.getText(BY_XPATH_CANCEL, Duration.ZERO));

			//	내보내기(백업)	//*[@id="tabcontrol"]/ul/li[2]/a
			By BY_XPATH_TAB_EXPORT = By.xpath("//*[@id='tabcontrol']/ul/li/a[contains(text(),'내보내기')]");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "내보내기(백업)", driver.getText(BY_XPATH_TAB_EXPORT, Duration.ZERO));
			driver.presenceOfElementLocated(BY_XPATH_TAB_EXPORT, DEFAULT_TIMEOUT_DURATION);
			driver.clickIfExist(BY_XPATH_TAB_EXPORT);
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "내보내기(백업)", driver.getText(BY_XPATH_TAB_EXPORT, Duration.ZERO));

			//	캘린더::선택활성화	//*[@id="export"]/div[1]/div[3]/div/div[1]/div
			By BY_XPATH_SELECT_BUTTON = By.xpath("//*[@id='export']//div[contains(@class,'selectbox-box')]/div[contains(@class,'selectbox-label')]");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "캘린더::선택활성화", driver.getText(BY_XPATH_SELECT_BUTTON, Duration.ZERO));

			//	선택창		//*[@id="export"]/div[1]/div[3]/div/div[2]
			By BY_XPATH_SELECT_POPUP = By.xpath("//*[@id='export']//div[contains(@class,'_calendar_selectbox')]/div[contains(@class,'selectbox-layer')]");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "선택창", driver.getText(BY_XPATH_SELECT_POPUP, Duration.ZERO));

			if (!driver.isDisplayed(BY_XPATH_SELECT_POPUP)) {
				log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "내보내기(백업)", driver.getText(BY_XPATH_SELECT_BUTTON, Duration.ZERO));
				driver.clickIfExist(BY_XPATH_SELECT_BUTTON);
				log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "내보내기(백업)", driver.getText(BY_XPATH_SELECT_BUTTON, Duration.ZERO));
			}

			//	달력	//*[@id="export"]/div[1]/div[3]/div/div[2]/div/ul/li[4]
			By BY_XPATH_SELECT_CALENDAR = By.xpath(String.format("//*[@id='export']//li[contains(@class,'selectbox-item') and contains(text(),'%s')]", calendar));
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "달력", driver.getText(BY_XPATH_SELECT_CALENDAR, Duration.ZERO));
			driver.clickIfExist(BY_XPATH_SELECT_CALENDAR);
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "달력", driver.getText(BY_XPATH_SELECT_CALENDAR, Duration.ZERO));

			//	전체 일정	//*[@id="export"]/div[1]/ul/li[1]/label	//*[@id="all_schedule"]
			By BY_XPATH_ALL_SCHEDULE = By.xpath("//*[@id='all_schedule']");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "전체 일정", driver.getAttributeLast(BY_XPATH_ALL_SCHEDULE, "checked", 1, "NaN"));
			driver.clickIfExist(BY_XPATH_ALL_SCHEDULE);
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "전체 일정", driver.getAttributeLast(BY_XPATH_ALL_SCHEDULE, "checked", 1, "NaN"));
			
			Set<String> donwloadFiles = donwloadFiles(null);

			//	내보내기(백업)	//*[@id="footer"]/button[1]
			By BY_XPATH_BACKUP_BUTTON = By.xpath("//*[@id='footer']/button/strong[contains(text(),'내보내기(백업)')]/..");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "내보내기(백업)", driver.getText(BY_XPATH_BACKUP_BUTTON, Duration.ZERO));
			driver.clickIfExist(BY_XPATH_BACKUP_BUTTON);
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "내보내기(백업)", driver.getText(BY_XPATH_BACKUP_BUTTON, Duration.ZERO));
			
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "current window", driver.getWindowHandle());
			String filename = waitUntilDownloadComplete(donwloadFiles);
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "filename", filename);

			//	취소	//*[@id="footer"]/button[3]
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "current window", driver.getWindowHandle());
			driver.switchTo().window(popup);
//			By BY_XPATH_CANCEL = By.xpath("//*[@id='footer']/button[contains(@class,'_button_cancel')]");
			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "취소", driver.getText(BY_XPATH_CANCEL, Duration.ZERO));
			driver.clickIfExist(BY_XPATH_CANCEL);
//			log.debug("{} download(『{}』) - 『{}』『{}』", Utility.indentMiddle(), calendar, "취소", driver.getText(BY_XPATH_CANCEL, Duration.ZERO));

			log.info("{} 『{}』 download(『{}』) - {}", Utility.indentEnd(), filename, Utility.toStringPastTimeReadable(started));
			return filename;
		} catch (Exception e) {
			log.error("Exception:: {}", e.getLocalizedMessage(), e);
		} finally {
			//	'취소'를 눌러도 팝업이 남는 경우가 있고, 예외로 빠져나온 경우에도 팝업이 남으므로 직접 정리하고 본 창으로 돌아간다 #17
			closeOtherWindows(driver, mainWindowHandle);
		}

		log.info("{} {} download(『{}』) - {}", Utility.indentEnd(), "", Utility.toStringPastTimeReadable(started));
		return "";
	}

	private int upload(String filename) {
		log.info("{} upload(『{}』) - 『{}』", Utility.indentStart(), filename, VCALENDAR_ID);

		ChromeDriverWrapper driver = uploadBrowser.getDriver();
		String fullPath = new File(downloadBrowser.getDownloadDirectory(), filename).getPath();
		log.info("{} upload(『{}』) - 『{}』", Utility.indentMiddle(), filename, fullPath);
		try {
			Set<String> windowHandles = driver.getWindowHandles();
			String windowHandle = (String) windowHandles.toArray()[0];
			driver.switchTo().window(windowHandle);

			//	업로드 서버 API의 HTTP Basic 인증을 자동으로 처리한다 #12
			uploadServerAuth.prepare(driver, getUserUploadUrl());
			if (!navigateUpload(driver)) {
				throw new IllegalStateException("업로드 창을 열지 못했습니다: " + getUserUploadUrl());
			}

			driver.manage().timeouts().implicitlyWait(DEFAULT_TIMEOUT_DURATION);

			//	파일선택	/html/body/div[3]/div/div/div[2]/form/div[1]/div/input
			By BY_XPATH_FILE_SELECT = By.xpath("//form//input[contains(@type,'file')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "파일선택", driver.getText(BY_XPATH_FILE_SELECT, Duration.ZERO));
			driver.presenceOfElementLocated(BY_XPATH_FILE_SELECT, DEFAULT_TIMEOUT_DURATION);
			driver.sendKeys(BY_XPATH_FILE_SELECT, fullPath);
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "파일선택", driver.getText(BY_XPATH_FILE_SELECT, Duration.ZERO));
			
			//	Submit	/html/body/div[3]/div/div/div[2]/form/div[3]/div/button
			By BY_XPATH_SUBMIT_BUTTON = By.xpath("//form//div/button[contains(text(),'Submit')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Submit", driver.getText(BY_XPATH_SUBMIT_BUTTON, Duration.ZERO));
			driver.presenceOfElementLocated(BY_XPATH_SUBMIT_BUTTON, DEFAULT_TIMEOUT_DURATION);
			driver.clickIfExist(BY_XPATH_SUBMIT_BUTTON);
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "Submit", driver.getText(BY_XPATH_SUBMIT_BUTTON, Duration.ZERO));

			//	/html/body/div[3]/div/div/div[1]/div/div
			//	<div title="올린 파일 분석중" class="ms-0 me-1 align-middle spinner-grow text-warning"></div>
			By BY_XPATH_PROGRESS_UPLOADING = By.xpath("//div[contains(@title,'올린 파일 분석중')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "올린 파일 분석중", driver.getText(BY_XPATH_PROGRESS_UPLOADING, Duration.ZERO));
			if (!driver.waitUntilProgressDone(BY_XPATH_PROGRESS_UPLOADING, PROGRESS_APPEAR_TIMEOUT_DURATION, PROGRESS_DONE_TIMEOUT_DURATION)) {
				//	분석이 끝나지 않은 상태의 결과('No Create Data!')를 믿고 진행하면 안 된다
				throw new IllegalStateException("올린 파일 분석이 끝나지 않았습니다: " + filename);
			}
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "올린 파일 분석중", driver.getText(BY_XPATH_PROGRESS_UPLOADING, Duration.ZERO));

			//	No Create Data!	/html/body/div[3]/div/div/div[2]/div/div[1]
			//	Create #4		/html/body/div[3]/div/div/div[2]/div/div[1]/h2/button
			By BY_XPATH_CREATE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[1]");
			By BY_XPATH_NO_CREATE_DATA = By.xpath("//div[contains(@class,'modal-body')]/div[contains(@class,'accordion')]/div[contains(text(),'No Create Data!')]");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "No Create Data!", driver.getText(BY_XPATH_NO_CREATE_DATA, Duration.ZERO));
			driver.waitUntilTextMatch(BY_XPATH_CREATE_DATA, "((No Create Data!)|(Create #[0-9]+))");
			log.debug("{} upload(...) - 『{}』『{}』", Utility.indentMiddle(), "No Create Data!", driver.getText(BY_XPATH_NO_CREATE_DATA, Duration.ZERO));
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

	//	'올리기'를 클릭해 파일선택 input이 나타날 때까지 반복한다.
	//	로그인 창이 뜨면 로그인이 끝날 때까지 기다렸다가 '올리기'를 다시 클릭한다. #6
	private boolean navigateUpload(ChromeDriverWrapper driver) {
		log.info("{} navigateUpload(...)", Utility.indentStart());
		long started = System.currentTimeMillis();

		String url = getUserUploadUrl();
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

	//	달력 마우스 오버 → 메뉴 열기 → 가져오기/내보내기(백업) → 내보내기 팝업 창. #11
	//	'메뉴 열기' 버튼은 달력에 마우스 오버해야 활성화된다. 오버가 풀리거나(실제 마우스 이동 등) 어느 단계든 실패하면
	//	마우스 오버부터 다시 시도한다. 팝업 창은 클릭 직후 바로 생기지 않을 수 있으므로 기다린다.
	private String openExportPopup(ChromeDriverWrapper driver, String calendar, Set<String> beforeWindowHandles) {
		log.info("{} openExportPopup(..., 『{}』)", Utility.indentStart(), calendar);
		long started = System.currentTimeMillis();

		//	개인	//*[@id="calendar_list_container"]/div[2]/ul/li[4]/a[2]/text()
		By BY_XPATH_CALENDAR = By.xpath(String.format("//*[@id='calendar_list_container']//li/a[contains(@title,'%s')]", calendar));
		//	메뉴 열기	//*[@id="calendar_list_container"]/div[2]/ul/li[4]/a[3]/span
		By BY_XPATH_OPEN_MENU = By.xpath(String.format("//*[@id='calendar_list_container']//li/a[contains(@title,'%s')]/following-sibling::a[contains(@class,'_open_menu')]", calendar));
		//	가져오기/내보내기(백업)	/html/body/div[5]/div/ul[1]/li[2]/a
		By BY_XPATH_BACKUP = By.xpath("//body/div//li[@class='_export_calendar']/a[contains(text(),'내보내기')]");

		driver.presenceOfElementLocated(BY_XPATH_CALENDAR, DEFAULT_TIMEOUT_DURATION);
		for (int cx = 0; cx < EXPORT_MENU_MAX_TRY; cx++) {
			//	목록 아래쪽 달력은 창이 작으면 보이지 않아 오버가 안 되므로 먼저 스크롤한다
			driver.scrollTo(BY_XPATH_CALENDAR);
			boolean hovered = driver.mouseHover(BY_XPATH_CALENDAR);
			log.debug("{} openExportPopup(..., 『{}』) #{} - 『달력』『{}』 hover:{}", Utility.indentMiddle(), calendar, cx, driver.getText(BY_XPATH_CALENDAR, Duration.ZERO), hovered);

			if (!driver.waitUntilIsDisplayed(BY_XPATH_OPEN_MENU, true, EXPORT_MENU_TIMEOUT_DURATION)) {
				log.info("{} openExportPopup(..., 『{}』) #{} - 『메뉴 열기』 버튼이 활성화되지 않음, 다시 마우스 오버", Utility.indentMiddle(), calendar, cx);
				continue;
			}
			driver.clickIfExist(BY_XPATH_OPEN_MENU);

			if (!driver.waitUntilIsDisplayed(BY_XPATH_BACKUP, true, EXPORT_MENU_TIMEOUT_DURATION)) {
				log.info("{} openExportPopup(..., 『{}』) #{} - 『가져오기/내보내기(백업)』 메뉴가 보이지 않음, 다시 마우스 오버", Utility.indentMiddle(), calendar, cx);
				continue;
			}
			driver.clickIfExist(BY_XPATH_BACKUP);

			String popup = waitUntilNewWindow(driver, beforeWindowHandles, EXPORT_POPUP_TIMEOUT_DURATION);
			if (popup != null) {
				log.info("{} 『{}』 openExportPopup(..., 『{}』) #{} - {}", Utility.indentEnd(), popup, calendar, cx, Utility.toStringPastTimeReadable(started));
				return popup;
			}
			log.info("{} openExportPopup(..., 『{}』) #{} - 내보내기 창이 열리지 않음, 다시 마우스 오버", Utility.indentMiddle(), calendar, cx);
		}

		log.warn("{} null openExportPopup(..., 『{}』) - {}", Utility.indentEnd(), calendar, Utility.toStringPastTimeReadable(started));
		return null;
	}

	/**
	 * 본 창을 뺀 나머지 창(내보내기 팝업 등)을 닫고 본 창으로 돌아간다. #17
	 * '취소'로 스스로 닫히는 중일 수 있으므로 잠시 기다린 뒤에도 남아 있는 창만 닫는다.
	 * 정리에 실패해도 흐름을 막지 않도록 예외는 로그만 남긴다.
	 */
	private void closeOtherWindows(ChromeDriverWrapper driver, String mainWindowHandle) {
		if (mainWindowHandle == null) {
			return;
		}

		try {
			long started = System.currentTimeMillis();
			Set<String> others = otherWindowHandles(driver, mainWindowHandle);
			while (!others.isEmpty() && System.currentTimeMillis() - started < POPUP_CLOSE_WAIT_DURATION.toMillis()) {
				Utility.sleep(PAUSE_MILLIS);
				others = otherWindowHandles(driver, mainWindowHandle);
			}

			for (String handle : others) {
				try {
					driver.switchTo().window(handle);
					driver.close();
					log.info("{} closeOtherWindows(...) - 남은 창 닫음 - 『{}』", Utility.indentMiddle(), handle);
				} catch (Exception e) {
					log.warn("{} closeOtherWindows(...) - 창 닫기 실패 - 『{}』 - {}", Utility.indentMiddle(), handle, e.getLocalizedMessage());
				}
			}
			driver.switchTo().window(mainWindowHandle);
		} catch (Exception e) {
			log.warn("{} closeOtherWindows(...) - {}", Utility.indentMiddle(), e.getLocalizedMessage());
		}
	}

	private Set<String> otherWindowHandles(ChromeDriverWrapper driver, String mainWindowHandle) {
		Set<String> handles = new LinkedHashSet<>(driver.getWindowHandles());
		handles.remove(mainWindowHandle);
		return handles;
	}

	private String waitUntilNewWindow(ChromeDriverWrapper driver, Set<String> beforeWindowHandles, Duration timeout) {
		long started = System.currentTimeMillis();
		do {
			String handle = neo(beforeWindowHandles, driver.getWindowHandles());
			if (handle != null && !handle.isEmpty()) {
				return handle;
			}
			Utility.sleep(PAUSE_MILLIS);
		} while (System.currentTimeMillis() - started < timeout.toMillis());

		return null;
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

	private String neo(Set<String> before, Set<String> now) {
		log.debug("{} neo(『{}』, 『{}』)", Utility.indentStart(), before, now);

		for (String handle : now) {
			if (before.contains(handle)) {
				continue;
			}
			
			log.debug("{} 『{}』 neo(『{}』, 『{}』)", Utility.indentEnd(), handle, before, now);
			return handle;
		}

		log.debug("{} 『{}』 neo(『{}』, 『{}』)", Utility.indentEnd(), "", before, now);
		return "";
	}

}
