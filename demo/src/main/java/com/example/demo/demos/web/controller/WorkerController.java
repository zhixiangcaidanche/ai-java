package com.example.demo.demos.web.controller;

import com.example.demo.demos.web.common.R;
import com.example.demo.demos.web.pojo.Worker;
import com.example.demo.demos.web.service.WorkerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Worker REST API
 * 前端 ModelStatePage.vue 改用这里替代 localStorage('app-roles')
 *
 * GET    /api/workers                          列出所有
 * GET    /api/workers?provider=local|cloud    按来源过滤
 * GET    /api/workers/leader                   ⭐ 查当前 Leader(最多 1 个)
 * GET    /api/workers/workers-only             ⭐ 列除 Leader 外的所有 Worker
 * GET    /api/workers/{id}                     查单个
 * POST   /api/workers                          新增 {name, systemPrompt, model, provider, isLeader?}
 * PUT    /api/workers/{id}                     更新(不可改 is_leader)
 * DELETE /api/workers/{id}                     删除
 * POST   /api/workers/{id}/leader              ⭐ 设该 Worker 为 Leader(全局唯一)
 */
@RestController
@RequestMapping("/api/workers")
@CrossOrigin
@RequiredArgsConstructor
public class WorkerController {

    private final WorkerService workerService;

    @GetMapping
    public R<List<Worker>> list(@RequestParam(required = false) String provider) {
        List<Worker> data = (provider == null || provider.isEmpty())
                ? workerService.listAll()
                : workerService.listByProvider(provider);
        return R.ok(data);
    }

    /** ⭐ 查当前 Leader */
    @GetMapping("/leader")
    public R<Worker> getLeader() {
        Worker w = workerService.findLeader();
        return R.ok(w); // 可能为 null,前端按 200+null 处理
    }

    /** ⭐ 列除 Leader 外的 Worker */
    @GetMapping("/workers-only")
    public R<List<Worker>> listWorkersOnly() {
        return R.ok(workerService.listWorkersOnly());
    }

    @GetMapping("/{id}")
    public R<Worker> findOne(@PathVariable Integer id) {
        Worker w = workerService.findById(id);
        return w == null ? R.fail("Worker 不存在") : R.ok(w);
    }

    @PostMapping
    public R<Worker> create(@RequestBody Worker worker) {
        return R.ok(workerService.create(worker));
    }

    @PutMapping("/{id}")
    public R<Worker> update(@PathVariable Integer id, @RequestBody Worker worker) {
        return R.ok(workerService.update(id, worker));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Integer id) {
        workerService.delete(id);
        return R.ok();
    }

    /** ⭐ 设该 Worker 为 Leader */
    @PostMapping("/{id}/leader")
    public R<Worker> setLeader(@PathVariable Integer id) {
        return R.ok(workerService.setLeader(id));
    }
}
