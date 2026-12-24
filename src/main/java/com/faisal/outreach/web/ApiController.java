package com.faisal.outreach.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.faisal.outreach.core.AiService;
import com.faisal.outreach.core.BackupService;
import com.faisal.outreach.core.EmailTemplate;
import com.faisal.outreach.core.OutreachApi;
import com.faisal.outreach.core.OutreachService;
import com.faisal.outreach.core.Requests;
import com.faisal.outreach.core.ResumeFile;
import com.faisal.outreach.core.SendQueue;
import com.faisal.outreach.core.TemplateRenderer;
import com.faisal.outreach.core.Workspaces;

/** JSON API used by the web UI. Each method is a single call into the signed-in user's workspace. */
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
    private OutreachApi api() {
        return workspaces.api((String) request.getAttribute(AccessFilter.ACCOUNT));
    }

    private AiService ai() {
        return workspaces.ai((String) request.getAttribute(AccessFilter.ACCOUNT));
    }

    @GetMapping("/ai")
    public AiService.View aiSettings() {
        return ai().view();
    }

    @PutMapping("/ai")
    public AiService.View updateAi(@RequestBody Requests.AiChange body) {
        return ai().update(body);
    }

    @GetMapping("/ai/models")
    public Map<String, List<String>> aiModels() {
        return Map.of("models", ai().models());
    }

    @PostMapping("/ai/chat")
    public Map<String, String> chat(@RequestBody Requests.Chat body) {
        return Map.of("reply", ai().chat(body));
    }

    @PostMapping("/ai/write")
    public AiService.Draft write(@RequestBody Requests.AiWrite body) {
        return ai().write(body);
    }

    @GetMapping("/state")
    public OutreachApi.State state() {
        return api().state();
    }

    @GetMapping("/pulse")
    public OutreachApi.Pulse pulse() {
        return api().pulse();
    }

    @PostMapping("/compose/preview")
    public OutreachService.Composed preview(@RequestBody Requests.Compose body) {
        return api().preview(body);
    }

    @PostMapping("/compose/send")
    public OutreachApi.ActionResult submit(@RequestBody Requests.Compose body) {
        return api().submit(body);
    }

    @PostMapping("/compose/test")
    public Map<String, String> sendTest(@RequestBody Requests.Compose body) {
        return Map.of("sentTo", api().sendTest(body));
    }

    @GetMapping("/applications/{id}")
    public OutreachApi.ApplicationView application(@PathVariable("id") String id) {
        return api().application(id);
    }

    @PutMapping("/applications/{id}")
    public OutreachApi.ApplicationView details(@PathVariable("id") String id, @RequestBody Requests.Details body) {
        return api().details(id, body);
    }

    @DeleteMapping("/applications/{id}")
    public Map<String, Boolean> delete(@PathVariable("id") String id) {
        api().delete(id);
        return Map.of("ok", true);
    }

    @PostMapping("/applications/{id}/follow-up/preview")
    public OutreachService.Composed previewFollowUp(@PathVariable("id") String id,
                                                    @RequestBody Requests.FollowUp body) {
        return api().previewFollowUp(id, body);
    }

    @PostMapping("/applications/{id}/follow-up")
    public OutreachApi.ActionResult followUp(@PathVariable("id") String id, @RequestBody Requests.FollowUp body) {
        return api().followUp(id, body);
    }

    @PostMapping("/applications/{id}/send")
    public OutreachApi.ActionResult send(@PathVariable("id") String id, @RequestBody Requests.Send body) {
        return api().send(id, body);
    }

    @PostMapping("/applications/{id}/retry")
    public OutreachApi.ActionResult retry(@PathVariable("id") String id) {
        return api().retry(id);
    }

    @PostMapping("/applications/{id}/cancel")
    public OutreachApi.ApplicationView cancel(@PathVariable("id") String id) {
        return api().cancelSchedule(id);
    }

    @PostMapping("/applications/{id}/stage")
    public OutreachApi.ApplicationView stage(@PathVariable("id") String id, @RequestBody Requests.Stage body) {
        return api().stage(id, body);
    }

    @PostMapping("/applications/{id}/snooze")
    public OutreachApi.ApplicationView snooze(@PathVariable("id") String id, @RequestBody Requests.Snooze body) {
        return api().snooze(id, body);
    }

    @GetMapping("/applications.csv")
    public ResponseEntity<byte[]> csv() {
        return download("applications.csv", new MediaType("text", "csv", StandardCharsets.UTF_8),
                api().exportCsv().getBytes(StandardCharsets.UTF_8), false);
    }

    @PostMapping("/follow-ups/send")
    public SendQueue.Status sendDueFollowUps(@RequestBody Requests.Ids body) {
        return api().sendDueFollowUps(body);
    }

    @PostMapping("/bulk/check")
    public OutreachApi.BulkCheck bulkCheck(@RequestBody Requests.Bulk body) {
        return api().bulkCheck(body);
    }

    @PostMapping("/bulk/start")
    public SendQueue.Status bulkStart(@RequestBody Requests.Bulk body) {
        return api().bulkStart(body);
    }

    @PostMapping("/queue/cancel")
    public SendQueue.Status cancelQueue() {
        return api().cancelQueue();
    }

    @PostMapping("/templates")
    public EmailTemplate createTemplate(@RequestBody Requests.Template body) {
        return api().createTemplate(body);
    }

    @PutMapping("/templates/{id}")
    public EmailTemplate updateTemplate(@PathVariable("id") String id, @RequestBody Requests.Template body) {
        return api().updateTemplate(id, body);
    }

    @DeleteMapping("/templates/{id}")
    public Map<String, Boolean> deleteTemplate(@PathVariable("id") String id) {
        api().deleteTemplate(id);
        return Map.of("ok", true);
    }

    @PostMapping("/templates/preview")
    public TemplateRenderer.Rendered previewTemplate(@RequestBody Requests.Template body) {
        return api().previewTemplate(body);
    }

    @PostMapping("/resumes")
    public List<OutreachApi.ResumeView> uploadResume(@RequestParam("file") MultipartFile file) throws IOException {
        return api().uploadResume(file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/resumes/{id}/file")
    public ResponseEntity<byte[]> resume(@PathVariable("id") String id) {
        ResumeFile file = api().resume(id);
        return download(file.fileName(), MediaType.APPLICATION_PDF, file.data(), true);
    }

    @DeleteMapping("/resumes/{id}")
    public List<OutreachApi.ResumeView> deleteResume(@PathVariable("id") String id) {
        return api().deleteResume(id);
    }

    @PutMapping("/settings")
    public OutreachApi.SettingsView updateSettings(@RequestBody Requests.SettingsChange body) {
        return api().updateSettings(body);
    }

    @PostMapping("/settings/test-connection")
    public Map<String, Boolean> testConnection() {
        api().testConnection();
        return Map.of("ok", true);
    }

    @GetMapping("/backup")
    public BackupService.Data backup(@RequestParam(name = "resumes", defaultValue = "true") boolean resumes) {
        return api().backup(resumes);
    }

    @PostMapping("/backup/restore")
    public BackupService.Report restore(@RequestBody BackupService.Data data) {
        return api().restore(data);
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
