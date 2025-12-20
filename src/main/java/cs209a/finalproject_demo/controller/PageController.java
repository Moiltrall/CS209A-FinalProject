package cs209a.finalproject_demo.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {

    /**
     * Homepage
     * http://localhost:8080/
     */
    @GetMapping("/")
    public String index() {
        return "index";   // templates/index.html
    }

    /**
     * Task 1: Topic Trends
     * http://localhost:8080/task1
     */
    @GetMapping("/task1")
    public String task1() {
        return "task1";   // templates/task1.html
    }

    /**
     * Task 2: Topic Co-occurrence
     */
    @GetMapping("/task2")
    public String task2() {
        return "task2";   // templates/task2.html
    }

    /**
     * Task 3: Multithreading Pitfalls
     */
    @GetMapping("/task3")
    public String task3() {
        return "task3";   // templates/task3.html
    }

    /**
     * Task 4: Solvable vs Hard-to-Solve
     */
    @GetMapping("/task4")
    public String task4() {
        return "task4";   // templates/task4.html
    }
}
