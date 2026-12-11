package kr.andold.ics.helper.service;

import java.io.File;
import java.util.List;

import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import kr.andold.utils.Utility;
import lombok.extern.slf4j.Slf4j;

/**
 * 앱 실행 시 다운로드 디렉토리(~/Downloads)에 남아 있는 이전 내보내기 파일을 지운다. #9
 * 사용자의 실제 다운로드 디렉토리이므로, 이 앱이 내려받는 파일 이름 패턴과 일치하는 파일만 지운다.
 */
@Slf4j
@Component
public class DownloadDirectoryCleaner {
	private static final List<String> PATTERNS = List.of(
			CrawlNaverService.DOWNLOAD_FILE_PATTERN,
			CrawlGoogleService.DOWNLOAD_FILE_PATTERN);

	@PostConstruct
	public void clean() {
		File directory = new File(String.format("%s/Downloads", System.getProperty("user.home")));
		log.info("{} clean() - 『{}』", Utility.indentStart(), directory);

		File[] files = directory.listFiles(File::isFile);
		if (files == null) {
			log.info("{} clean() - 디렉토리 없음 - 『{}』", Utility.indentEnd(), directory);
			return;
		}

		int count = 0;
		for (File file : files) {
			String name = file.getName();
			if (PATTERNS.stream().noneMatch(name::matches)) {
				continue;
			}

			if (file.delete()) {
				count++;
				log.debug("{} clean() - 삭제 - 『{}』", Utility.indentMiddle(), name);
			} else {
				log.warn("{} clean() - 삭제 실패 - 『{}』", Utility.indentMiddle(), name);
			}
		}

		log.info("{} #{} clean() - 『{}』", Utility.indentEnd(), count, directory);
	}

}
