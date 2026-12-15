package com.rahmah.shoppingcart;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point. {@code @SpringBootApplication} starts Spring Boot, which finds every component
 * ({@code @RestController}, {@code @Service}, {@code @Component}, repositories) in this package and its
 * sub-packages, creates them, and injects their dependencies through their constructors.
 */
@SpringBootApplication
public class ShoppingCartApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(ShoppingCartApiApplication.class, args);
	}

}
