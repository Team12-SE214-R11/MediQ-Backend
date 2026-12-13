package com.mediq.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Properties;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Bảo đảm dữ liệu demo (tài khoản mẫu, mật khẩu công khai, nội dung y tế mẫu) không bao giờ nằm trong
 * cấu hình Flyway mặc định, tức cấu hình mà production dùng. Không cần database.
 */
class FlywaySeedIsolationTest {

	private static final String DEFAULT_LOCATION = "classpath:db/migration";
	private static final String SEED_DIR = "db/seed";
	private static final String PROD_SEED_DIR = "db/seed-prod";
	/** Mật khẩu công khai của tài khoản demo (nằm trong comment của file seed). */
	private static final String DEMO_PASSWORD_HASH = "$2a$12$ai8Xeo2yM8HLANkDiANoD.oUGmtk/YCRSZzdFaV29jDN2ih7JZ9QS";

	private static Properties yaml(String name) {
		YamlPropertiesFactoryBean f = new YamlPropertiesFactoryBean();
		f.setResources(new ClassPathResource(name));
		return f.getObject();
	}

	private static String locations(Properties p) {
		return p.getProperty("spring.flyway.locations", "");
	}

	@Test
	void defaultFlywayLocationsDoNotIncludeSeed() {
		String locations = locations(yaml("application.yml"));
		assertThat(locations).isEqualTo(DEFAULT_LOCATION);
		assertThat(locations).doesNotContain("seed");
	}

	@Test
	void defaultMigrationFolderHasNoDemoData() throws IOException {
		Resource[] migrations = new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/*.sql");
		assertThat(migrations).isNotEmpty();
		for (Resource r : migrations) {
			String sql = r.getContentAsString(StandardCharsets.UTF_8);
			assertThat(sql).as(r.getFilename() + " chứa mật khẩu demo công khai").doesNotContain(DEMO_PASSWORD_HASH);
			assertThat(r.getFilename()).as("migration mặc định không được là seed").doesNotContainIgnoringCase("seed");
			assertThat(Pattern.compile("INSERT\\s+INTO\\s+(accounts|questions|articles|comments|doctor_verifications|revisions)\\b",
					Pattern.CASE_INSENSITIVE).matcher(sql).find())
					.as(r.getFilename() + " chứa dữ liệu nội dung mẫu").isFalse();
		}
	}

	@Test
	void seedIsKeptOutsideDefaultMigrationFolder() throws IOException {
		Resource[] seeds = new PathMatchingResourcePatternResolver().getResources("classpath:" + SEED_DIR + "/*.sql");
		assertThat(Arrays.stream(seeds).map(Resource::getFilename)).containsExactly("V1_1__seed_data.sql");
	}

	@Test
	void seedIsOnlyEnabledByDevProfile() {
		assertThat(locations(yaml("application-dev.yml"))).isEqualTo(DEFAULT_LOCATION + ",classpath:" + SEED_DIR);
	}

	@Test
	void prodProfileOnlyIncludesProdSeedWithoutDemoData() throws IOException {
		String prodLocations = locations(yaml("application-prod.yml"));
		assertThat(prodLocations).isEqualTo(DEFAULT_LOCATION + ",classpath:" + PROD_SEED_DIR);
		assertThat(prodLocations).doesNotContain("classpath:" + SEED_DIR + ",");
		assertThat(prodLocations).doesNotEndWith("classpath:" + SEED_DIR);

		Resource[] prodSeeds = new PathMatchingResourcePatternResolver().getResources("classpath:" + PROD_SEED_DIR + "/*.sql");
		assertThat(Arrays.stream(prodSeeds).map(Resource::getFilename)).containsExactly("V1_2__seed_tags.sql");
		for (Resource r : prodSeeds) {
			String sql = r.getContentAsString(StandardCharsets.UTF_8);
			assertThat(sql).as(r.getFilename() + " chứa mật khẩu demo công khai").doesNotContain(DEMO_PASSWORD_HASH);
			assertThat(Pattern.compile("INSERT\\s+INTO\\s+(accounts|questions|articles|comments|doctor_verifications|revisions)\\b",
					Pattern.CASE_INSENSITIVE).matcher(sql).find())
					.as(r.getFilename() + " chứa dữ liệu nội dung mẫu").isFalse();
		}
	}
}
