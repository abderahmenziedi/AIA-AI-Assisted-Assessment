import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import {
  Pipeline,
  PipelineTemplate,
  PipelineTemplateDetail,
  StepInput,
  VersionDetail,
} from './job.models';

/** Pipeline + template endpoints of the active organization. */
@Injectable({ providedIn: 'root' })
export class PipelinesApiService {
  private readonly api = inject(ApiService);

  listForJob(orgId: string, jobId: string): Observable<Pipeline[]> {
    return this.api.get<Pipeline[]>(`/orgs/${orgId}/jobs/${jobId}/pipelines`);
  }

  create(orgId: string, jobId: string, name: string, templateId?: string): Observable<Pipeline> {
    return this.api.post<Pipeline>(`/orgs/${orgId}/jobs/${jobId}/pipelines`, {
      name,
      templateId: templateId ?? null,
    });
  }

  saveDraft(
    orgId: string,
    jobId: string,
    pipelineId: string,
    steps: StepInput[],
    name?: string,
  ): Observable<Pipeline> {
    return this.api.put<Pipeline>(`/orgs/${orgId}/jobs/${jobId}/pipelines/${pipelineId}/draft`, {
      name: name ?? null,
      steps,
    });
  }

  discardDraft(orgId: string, jobId: string, pipelineId: string): Observable<Pipeline> {
    return this.api.delete<Pipeline>(`/orgs/${orgId}/jobs/${jobId}/pipelines/${pipelineId}/draft`);
  }

  activate(
    orgId: string,
    jobId: string,
    pipelineId: string,
    versionNo: number,
  ): Observable<Pipeline> {
    return this.api.post<Pipeline>(
      `/orgs/${orgId}/jobs/${jobId}/pipelines/${pipelineId}/versions/${versionNo}/activate`,
    );
  }

  getVersion(
    orgId: string,
    jobId: string,
    pipelineId: string,
    versionNo: number,
  ): Observable<VersionDetail> {
    return this.api.get<VersionDetail>(
      `/orgs/${orgId}/jobs/${jobId}/pipelines/${pipelineId}/versions/${versionNo}`,
    );
  }

  listTemplates(orgId: string): Observable<PipelineTemplate[]> {
    return this.api.get<PipelineTemplate[]>(`/orgs/${orgId}/pipeline-templates`);
  }

  saveAsTemplate(
    orgId: string,
    pipelineId: string,
    name: string,
    description?: string,
  ): Observable<PipelineTemplate> {
    return this.api.post<PipelineTemplate>(`/orgs/${orgId}/pipeline-templates`, {
      name,
      description: description ?? null,
      pipelineId,
    });
  }

  getTemplate(orgId: string, templateId: string): Observable<PipelineTemplateDetail> {
    return this.api.get<PipelineTemplateDetail>(
      `/orgs/${orgId}/pipeline-templates/${templateId}`,
    );
  }

  deleteTemplate(orgId: string, templateId: string): Observable<void> {
    return this.api.delete<void>(`/orgs/${orgId}/pipeline-templates/${templateId}`);
  }
}
