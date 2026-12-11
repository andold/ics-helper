package kr.andold.ics.helper.service;

import org.openqa.selenium.Dimension;
import org.openqa.selenium.Point;
import org.openqa.selenium.WebDriver.Window;
import org.openqa.selenium.chrome.ChromeOptions;

import kr.andold.utils.Utility;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ChromeDriverWrapper extends kr.andold.utils.ChromeDriverWrapper {
	protected static final int PAUSE = 100;

	public ChromeDriverWrapper(ChromeOptions chromeOptions) {
		super(chromeOptions);
	}

	/**
	 * 화면을 12등분한 격자 기준으로 창을 배치한다. (household-helper MainFrame.arrangeWindow 방식)
	 * 화면 크기를 AWT로 구하면 DPI 배율, 창 테두리 때문에 Chrome 좌표와 몇 px 어긋나 창이 화면 밖으로 나간다.
	 * 그래서 창을 최대화한 뒤 Chrome이 알려주는 위치/크기를 격자의 기준으로 쓴다.
	 *
	 * @param column 왼쪽 위치(12등분 기준 열)
	 * @param row 위쪽 위치(12등분 기준 행)
	 * @param width 너비(12등분 기준 열 수)
	 * @param height 높이(12등분 기준 행 수)
	 */
	public void placeByScreen(int column, int row, int width, int height) {
		log.info("{} placeByScreen({}, {}, {}, {})", Utility.indentStart(), column, row, width, height);

		Window window = manage().window();
		window.maximize();
		Point screenPosition = window.getPosition();
		Dimension screenSize = window.getSize();

		window.setSize(new Dimension(screenSize.getWidth() * width / 12, screenSize.getHeight() * height / 12));
		window.setPosition(new Point(screenPosition.getX() + screenSize.getWidth() * column / 12, screenPosition.getY() + screenSize.getHeight() * row / 12));

		log.info("{} placeByScreen(...) - 『{}』『{}』 화면『{}』『{}』", Utility.indentEnd(), window.getPosition(), window.getSize(), screenPosition, screenSize);
	}

}
