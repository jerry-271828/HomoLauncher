import { EventHub, Xb_EventKey, Xb_GameMenuState, Xb_getPersistence,
  Xb_GlobalContext, Xb_getAppStore,
  Xb_ToastUtil } from "xb_components"
import { fileIo } from "@kit.CoreFileKit";
import { jvmLauncher } from "../core/JVMLauncher";
import { HomlViewModel } from "../core/HomlViewModel";

@ComponentV2
export struct LogsView{
  @Local menuState?: Xb_GameMenuState = Xb_getPersistence(Xb_GameMenuState, ()=> new Xb_GameMenuState())
  @Local logs:string[]= [];

  aboutToDisappear(): void {
    if(this.menuState != null){
      this.menuState!.showLogs = false
    }
  }
  aboutToAppear(): void {
    jvmLauncher.bridge.on_crash_message((message)=>{
      Xb_ToastUtil.showToast({message:message })
      this.logs.push(message)
      this.menuState!.showLogs = true;
    })
    jvmLauncher.bridge.on_log_message((message)=>{
      this.logs.push(message)
    })
    jvmLauncher.bridge.on_nominal_exit((signal)=>{
      this.menuState!.showLogs = true;
    })
    EventHub.on(Xb_EventKey.exportLogs, ()=>{
      this.saveLogs()
    })
  }
  async saveLogs() {
    try {
      if (Xb_GlobalContext.downloadDir === "") {
        await Xb_GlobalContext.initDownloadDir()
      }
      const dest = Xb_GlobalContext.downloadDir
      if (!dest) {
        Xb_ToastUtil.showToast({message: "未选择下载目录"})
        return
      }
      const vm = Xb_getAppStore(HomlViewModel)
      const id = vm?.current?.id
      const notes: string[] = [`导出时间 ${new Date().toISOString()}，版本 ${id ?? '未知'}，运行时 ${jvmLauncher.jre}`,
        `启动器记录 ${this.logs.length} 条`]
      let latest = false
      let terrain = true
      if (vm && id) {
        const runDir = vm.getRunDirectory(id)
        // Client configs write under the profile. The legacy bundled XMLs use tempDir.
        const candidates: string[] = [runDir + "/logs/latest.log", Xb_GlobalContext.getContext().tempDir + "/latest.log"]
        const sharedLog = vm.gameRootDir + "/logs/latest.log"
        if (sharedLog !== candidates[0]) {
          candidates.push(sharedLog)
        }
        for (const src of candidates) {
          if (await this.copySessionFile(src, dest + "/latest.log", notes)) {
            latest = true
            break
          }
        }
        const crashes = runDir + "/crash-reports"
        try {
          if (await fileIo.access(crashes)) {
            const files = (await fileIo.listFile(crashes)).filter(f => f.endsWith(".txt")).sort()
            if (files.length > 0) {
              const last = files[files.length - 1]
              await this.copySessionFile(crashes + "/" + last, dest + "/" + last, notes)
            }
          }
        } catch (e) {
          notes.push(`崩溃报告读取失败 [${e.code}] ${e.message}`)
        }
      } else {
        notes.push("没有当前游戏版本，无法确定游戏日志目录")
      }
      const trace = jvmLauncher.terrainLog
      if (trace) {
        terrain = await this.copySessionFile(trace, dest + trace.substring(trace.lastIndexOf("/")), notes)
      }
      const file = await fileIo.open(dest + "/logs.txt",
        fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC)
      try {
        await fileIo.write(file.fd, notes.join("\n") + "\n\n" + this.logs.join("\n"))
        await fileIo.fsync(file.fd)
      } finally {
        await fileIo.close(file.fd)
      }
      const missing: string[] = []
      if (!latest) missing.push("latest.log")
      if (!terrain) missing.push("渲染日志")
      Xb_ToastUtil.showToast({message: missing.length === 0 ? "日志已保存到下载目录" :
        "未能导出" + missing.join("、") + "，详情见下载目录 logs.txt"})
    } catch (e) {
      Xb_ToastUtil.showToast({message: "日志保存失败 " + e.message})
    }
  }

  private async copySessionFile(src: string, dst: string, notes: string[]): Promise<boolean> {
    try {
      if (!await fileIo.access(src)) {
        notes.push("文件不存在 " + src)
        return false
      }
      const info = await fileIo.stat(src)
      if (info.size === 0 || info.mtime < Math.floor(jvmLauncher.launchTime / 1000)) {
        notes.push(`跳过空文件或之前会话的日志 ${src}，字节数 ${info.size}，修改时间 ${info.mtime}`)
        return false
      }
      if (src !== dst) {
        await fileIo.copyFile(src, dst)
      }
      notes.push(`已保存 ${src}，字节数 ${info.size}`)
      return true
    } catch (e) {
      notes.push(`导出失败 ${src} [${e.code}] ${e.message}`)
      return false
    }
  }

  build() {
    if(this.menuState!.showLogs){
      List(){
        ForEach(this.logs,(l:string)=>{
          ListItem(){
            Text(`${l}`).fontColor(Color.Red)
          }
        })
      }
    }
  }
}