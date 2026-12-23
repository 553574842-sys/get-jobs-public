package com.getjobs.application.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.worker.service.JobPlatformService;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
import java.util.Map;

/** Rejects a recovered uncertain checkpoint before an async controller can report "started". */
@Component
public class DeliveryStartGuard implements HandlerInterceptor,WebMvcConfigurer {
    private final ObjectProvider<JobPlatformService> platforms;private final ObjectMapper json;
    public DeliveryStartGuard(ObjectProvider<JobPlatformService> platforms,ObjectMapper json){this.platforms=platforms;this.json=json;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/boss/start","/api/liepin/start","/api/51job/start","/api/zhilian/start");}
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler)throws Exception{
        String[] path=request.getRequestURI().split("/");if(path.length<4)return true;String platform=path[2];
        var service=platforms.orderedStream().filter(p->p.getPlatformName().equals(platform)).findFirst().orElse(null);if(service==null)return true;
        var state=service.getStatus();
        if(Boolean.TRUE.equals(state.get("recovered"))&&"blocked".equals(state.get("phase"))&&!service.isRunning()){
            response.setStatus(409);response.setContentType("application/json;charset=UTF-8");response.setHeader("Cache-Control","no-store");
            json.writeValue(response.getWriter(),Map.of("success",false,"status","checkpoint_review_required","message",state.getOrDefault("message","上次任务结果待核对，请核对记录并结束旧任务后再开始")));return false;
        }
        return true;
    }
}
