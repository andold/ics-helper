package kr.andold.ics.helper.service;

import java.time.Duration;

import org.openqa.selenium.By;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.Point;
import org.openqa.selenium.Rectangle;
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
	 * 진행 표시(스피너)가 나타났다가 사라질 때까지 기다린다. #10
	 * 나타나기 전에 확인하면 바로 '사라짐'으로 판단해 분석이 끝나기 전 결과(초기 상태의 'No Create Data!')를 읽게 되므로,
	 * 먼저 나타나기를 기다린 뒤 사라지기를 기다린다.
	 *
	 * @param progress 진행 표시 요소
	 * @param appearTimeout 나타나기를 기다리는 최대 시간 (그 안에 안 나타나면 이미 끝난 것으로 본다)
	 * @param doneTimeout 사라지기를 기다리는 최대 시간
	 * @return 진행 표시가 사라졌으면 true, doneTimeout까지 남아 있으면 false
	 */
	public boolean waitUntilProgressDone(By progress, Duration appearTimeout, Duration doneTimeout) {
		log.info("{} waitUntilProgressDone(『{}』, {}, {})", Utility.indentStart(), progress, appearTimeout, doneTimeout);
		long started = System.currentTimeMillis();

		boolean appeared = waitUntilExist(progress, true, appearTimeout);
		boolean done = waitUntilExist(progress, false, doneTimeout);
		if (!done) {
			log.warn("{} waitUntilProgressDone(...) - 시간 초과, 진행 중 - 『{}』", Utility.indentMiddle(), progress);
		}

		log.info("{} {} waitUntilProgressDone(...) - 나타남:{} - {}", Utility.indentEnd(), done, appeared, Utility.toStringPastTimeReadable(started));
		return done;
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

	/**
	 * 현재 창(팝업 등)을 부모 창 영역의 가운데로 옮긴다. #15
	 * 창이 부모보다 크면 부모 크기로 줄여 부모 안쪽을 벗어나지 않게 한다.
	 * 실패해도 흐름을 막지 않도록 예외는 로그만 남긴다.
	 *
	 * @param parent 부모 창 영역
	 */
	public void placeInside(Rectangle parent) {
		log.info("{} placeInside(『{}』)", Utility.indentStart(), parent);
		try {
			Window window = manage().window();
			Dimension size = window.getSize();
			int width = Math.min(size.getWidth(), parent.getWidth());
			int height = Math.min(size.getHeight(), parent.getHeight());
			if (width != size.getWidth() || height != size.getHeight()) {
				window.setSize(new Dimension(width, height));
			}
			window.setPosition(new Point(parent.getX() + (parent.getWidth() - width) / 2, parent.getY() + (parent.getHeight() - height) / 2));
			log.info("{} placeInside(...) - 『{}』『{}』", Utility.indentEnd(), window.getPosition(), window.getSize());
		} catch (Exception e) {
			log.warn("{} placeInside(...) - 『{}』", Utility.indentEnd(), e.getLocalizedMessage());
		}
	}

}
