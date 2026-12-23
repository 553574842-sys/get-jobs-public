package com.getjobs.worker.online;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class Job51NativeDefaultsTest {
    @Test void onlyTheUnpersistableNewEmployerDefaultIsTolerated(){
        assertTrue(Job51FullOnlineExperience.newCompanyDefaults("[[\"text\",\"保留公司规模\",false],[\"checkbox\",\"on\",true]]","[[\"text\",\"保留公司规模\",false]]"));
        assertFalse(Job51FullOnlineExperience.newCompanyDefaults("[[\"text\",\"保留公司规模\",false],[\"checkbox\",\"on\",true]]","[[\"text\",\"改了公司规模\",false]]"));
        assertFalse(Job51FullOnlineExperience.newCompanyDefaults("[[\"checkbox\",\"on\",false]]","[]"));
        assertFalse(Job51FullOnlineExperience.newCompanyDefaults("[[\"checkbox\",\"other\",true]]","[]"));
    }
}
