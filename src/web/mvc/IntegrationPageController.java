package pt.uc.sd.googol.web.mvc;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class IntegrationPageController {

    @GetMapping("/integrations")
    public String integrations() {
        return "integrations";
    }
}
