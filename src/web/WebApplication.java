package pt.uc.sd.googol.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class WebApplication {

    public static void main(String[] args) {
        System.setProperty("sun.rmi.transport.tcp.connectTimeout", "2000");
        System.setProperty("sun.rmi.transport.tcp.readTimeout", "2000");
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "2000");
        SpringApplication.run(WebApplication.class, args);
    }
}
