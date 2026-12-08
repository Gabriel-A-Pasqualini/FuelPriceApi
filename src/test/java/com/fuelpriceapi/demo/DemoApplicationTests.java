package com.fuelpriceapi.demo;

import org.junit.jupiter.api.Test;
import com.fuelpriceapi.fuel.it.PostgisTestConfig;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(properties = {"fuel.importing.on-startup=false", "fuel.importing.schedule.enabled=false"})
@Import(PostgisTestConfig.class)
class DemoApplicationTests {

	@Test
	void contextLoads() {
	}

}
