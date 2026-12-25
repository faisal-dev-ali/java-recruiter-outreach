package com.faisal.outreach.web;

import com.faisal.outreach.core.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * JSON API used by the web UI. Each method is a single call into the signed-in user's workspace:
 * {@code read} when it changes nothing, {@code change} when the result has to be saved.
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final Workspaces workspaces;
    private final HttpServletRequest request;

    /** Spring injects a proxy that always refers to the request being handled. */
    public ApiController(Workspaces workspaces, HttpServletRequest request) {
        this.workspaces = workspaces;
        this.request = request;
    }

    /** The signed-in user's own data, chosen by the account id that {@link AccessFilter} set. */
    private String account() {
        return (String) request.getAttribute(AccessFilter.ACCOUNT);
    }

    private <T> T read(Function<OutreachApi, T> work) {
        return workspaces.read(account(), app -> work.apply(app.api()));
    }

    private <T> T change(Function<OutreachApi, T> work) {
        return workspaces.change(account(), app -> work.apply(app.api()));
    }

    /** Sends the next queued email. The browser asks while its queue has work. */
    @PostMapping("/queue/step")
    public OutreachApi.Pulse step() {
        return workspaces.step(account());
    }

    @GetMapping("/ai")
    public AiService.View aiSettings() {
        return workspaces.read(account(), app -> app.ai().view());
    }

    @PutMapping("/ai")
    public AiService.View updateAi(@RequestBody Requests.AiChange body) {
        return workspaces.change(account(), app -> app.ai().update(body));
    }

    @GetMapping("/ai/models")
    public Map<String, List<String>> aiModels() {
        return Map.of("models", workspaces.read(account(), app -> app.ai().models()));
    }

    @PostMapping("/ai/chat")
    public Map<String, String> chat(@RequestBody Requests.Chat body) {
        return Map.of("reply", workspaces.read(account(), app -> app.ai().chat(body)));
    }

    @PostMapping("/ai/write")
    public AiService.Draft write(@RequestBody Requests.AiWrite body) {
        return workspaces.read(account(), app -> app.ai().write(body));
    }

    @GetMapping("/state")
    public OutreachApi.State state() {
        return read(OutreachApi::state);
    }

    @GetMapping("/pulse")
    public OutreachApi.Pulse pulse() {
        return read(OutreachApi::pulse);
    }

    @PostMapping("/compose/preview")
    public OutreachService.Composed preview(@RequestBody Requests.Compose body) {
        return read(api -> api.preview(body));
    }

    @PostMapping("/compose/send")
    public OutreachApi.ActionResult submit(@RequestBody Requests.Compose body) {
        return change(api -> api.submit(body));
    }

    @PostMapping("/compose/test")
    public Map<String, String> sendTest(@RequestBody Requests.Compose body) {
        return Map.of("sentTo", change(api -> api.sendTest(body)));
    }

    @GetMapping("/applications/{id}")
    public OutreachApi.ApplicationView application(@PathVariable("id") String id) {
        return read(api -> api.application(id));
    }

    @PutMapping("/applications/{id}")
    public OutreachApi.ApplicationView details(@PathVariable("id") String id, @RequestBody Requests.Details body) {
        return change(api -> api.details(id, body));
    }

    @DeleteMapping("/applications/{id}")
    public Map<String, Boolean> delete(@PathVariable("id") String id) {
        change(api -> {
            api.delete(id);
            return null;
        });
        return Map.of("ok", true);
    }

    @PostMapping("/applications/{id}/follow-up/preview")
    public OutreachService.Composed previewFollowUp(@PathVariable("id") String id,
                                                    @RequestBody Requests.FollowUp body) {
        return read(api -> api.previewFollowUp(id, body));
    }

    @PostMapping("/applications/{id}/follow-up")
    public OutreachApi.ActionResult followUp(@PathVariable("id") String id, @RequestBody Requests.FollowUp body) {
        return change(api -> api.followUp(id, body));
    }

    @PostMapping("/applications/{id}/send")
    public OutreachApi.ActionResult send(@PathVariable("id") String id, @RequestBody Requests.Send body) {
        return change(api -> api.send(id, body));
    }

    @PostMapping("/applications/{id}/retry")
    public OutreachApi.ActionResult retry(@PathVariable("id") String id) {
        return change(api -> api.retry(id));
    }

    @PostMapping("/applications/{id}/cancel")
    public OutreachApi.ApplicationView cancel(@PathVariable("id") String id) {
        return change(api -> api.cancelSchedule(id));
    }

    @PostMapping("/applications/{id}/stage")
    public OutreachApi.ApplicationView stage(@PathVariable("id") String id, @RequestBody Requests.Stage body) {
        return change(api -> api.stage(id, body));
    }

    @PostMapping("/applications/{id}/snooze")
    public OutreachApi.ApplicationView snooze(@PathVariable("id") String id, @RequestBody Requests.Snooze body) {
        return change(api -> api.snooze(id, body));
    }

    @GetMapping("/applications.csv")
    public ResponseEntity<byte[]> csv() {
        return download("applications.csv", new MediaType("text", "csv", StandardCharsets.UTF_8),
                read(OutreachApi::exportCsv).getBytes(StandardCharsets.UTF_8), false);
    }

    @PostMapping("/follow-ups/send")
    public SendQueue.Status sendDueFollowUps(@RequestBody Requests.Ids body) {
        return change(api -> api.sendDueFollowUps(body));
    }

    @PostMapping("/bulk/check")
    public OutreachApi.BulkCheck bulkCheck(@RequestBody Requests.Bulk body) {
        return read(api -> api.bulkCheck(body));
    }

    @PostMapping("/bulk/start")
    public SendQueue.Status bulkStart(@RequestBody Requests.Bulk body) {
        return change(api -> api.bulkStart(body));
    }

    @PostMapping("/queue/cancel")
    public SendQueue.Status cancelQueue() {
        return change(OutreachApi::cancelQueue);
    }

    @PostMapping("/templates")
    public EmailTemplate createTemplate(@RequestBody Requests.Template body) {
        return change(api -> api.createTemplate(body));
    }

    @PutMapping("/templates/{id}")
    public EmailTemplate updateTemplate(@PathVariable("id") String id, @RequestBody Requests.Template body) {
        return change(api -> api.updateTemplate(id, body));
    }

    @DeleteMapping("/templates/{id}")
    public Map<String, Boolean> deleteTemplate(@PathVariable("id") String id) {
        change(api -> {
            api.deleteTemplate(id);
            return null;
        });
        return Map.of("ok", true);
    }

    @PostMapping("/templates/preview")
    public TemplateRenderer.Rendered previewTemplate(@RequestBody Requests.Template body) {
        return read(api -> api.previewTemplate(body));
    }

    @PostMapping("/resumes")
    public List<OutreachApi.ResumeView> uploadResume(@RequestParam("file") MultipartFile file) throws IOException {
        String name = file.getOriginalFilename();
        byte[] content = file.getBytes();
        return change(api -> api.uploadResume(name, content));
    }

    @GetMapping("/resumes/{id}/file")
    public ResponseEntity<byte[]> resume(@PathVariable("id") String id) {
        ResumeFile file = read(api -> api.resume(id));
        return download(file.fileName(), MediaType.APPLICATION_PDF, file.data(), true);
    }

    @DeleteMapping("/resumes/{id}")
    public List<OutreachApi.ResumeView> deleteResume(@PathVariable("id") String id) {
        return change(api -> api.deleteResume(id));
    }

    @PutMapping("/settings")
    public OutreachApi.SettingsView updateSettings(@RequestBody Requests.SettingsChange body) {
        return change(api -> api.updateSettings(body));
    }

    @PostMapping("/settings/test-connection")
    public Map<String, Boolean> testConnection() {
        read(api -> {
            api.testConnection();
            return null;
        });
        return Map.of("ok", true);
    }

    @GetMapping("/backup")
    public BackupService.Data backup(@RequestParam(name = "resumes", defaultValue = "true") boolean resumes) {
        return read(api -> api.backup(resumes));
    }

    @PostMapping("/backup/restore")
    public BackupService.Report restore(@RequestBody BackupService.Data data) {
        return change(api -> api.restore(data));
    }

    private static ResponseEntity<byte[]> download(String name, MediaType type, byte[] data, boolean inline) {
        ContentDisposition disposition = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(name, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(type)
                .body(data);
    }
}
