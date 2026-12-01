package kz.korkem.invoice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BackendApplication {

	public static void main(String[] args) {
		if (args.length == 1 && args[0].equals("migrate")) {
			Migrate.run();
			return;
		}
		SpringApplication.run(BackendApplication.class, args);
	}

}
