package org.example.workbench;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@SpringBootApplication
public class App {
    public static void main(String[] args){SpringApplication.run(App.class,args);}
    @Bean ThreadPoolTaskExecutor streams(){var e=new ThreadPoolTaskExecutor();e.setCorePoolSize(8);e.setMaxPoolSize(8);e.setQueueCapacity(8);e.setThreadNamePrefix("chat-stream-");e.initialize();return e;}
    @Bean WebMvcConfigurer async(ThreadPoolTaskExecutor streams){return new WebMvcConfigurer(){@Override public void configureAsyncSupport(AsyncSupportConfigurer c){c.setTaskExecutor(streams);c.setDefaultTimeout(75000);}};}
}
